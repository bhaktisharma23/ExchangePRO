package com.exchangepro.assistant;

import com.exchangepro.assistant.TradeInsight.Point;
import com.exchangepro.matching.OrderType;
import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns facts about an intended order into pros and cons for a beginner. A pure function (no I/O), so every rule
 * is unit-tested.
 *
 * <p>Principles: each point states the number it is based on; points about past prices always remind the reader
 * that the past does not decide the future; nothing is a recommendation. Thresholds are deliberately simple,
 * commonly used rules of thumb, listed as constants below.
 */
final class TradeInsightRules {

    /** Price this far (%) above/below its 50-day average counts as a trend. */
    static final BigDecimal TREND_PERCENT = new BigDecimal("3");
    /** Position in the 52-week range (%) counted as "near the high" / "near the low". */
    static final BigDecimal NEAR_HIGH = new BigDecimal("85");
    static final BigDecimal NEAR_LOW = new BigDecimal("15");
    /** Annualized volatility (%) counted as high / low. */
    static final BigDecimal HIGH_VOLATILITY = new BigDecimal("35");
    static final BigDecimal LOW_VOLATILITY = new BigDecimal("20");
    /** Largest fall from a peak (%) worth warning about. */
    static final BigDecimal BIG_DRAWDOWN = new BigDecimal("25");
    /** Move today (%) counted as a sharp move. */
    static final BigDecimal SHARP_MOVE_TODAY = new BigDecimal("3");
    /** Bid-ask spread (% of mid price) counted as wide. */
    static final BigDecimal WIDE_SPREAD = new BigDecimal("0.5");
    /** Limit price this far (%) from the best opposite price may wait a long time. */
    static final BigDecimal FAR_LIMIT = new BigDecimal("1");
    /** Share of available cash (%) above which a purchase is large / below which it is small. */
    static final BigDecimal LARGE_CASH_SHARE = new BigDecimal("50");
    static final BigDecimal SMALL_CASH_SHARE = new BigDecimal("20");
    /** Share of the portfolio (%) in one stock above which it is concentrated. */
    static final BigDecimal CONCENTRATED = new BigDecimal("25");
    /** Fewer days of history than this is flagged. */
    static final int SHORT_HISTORY_DAYS = 60;

    private TradeInsightRules() {}

    /**
     * The user's own position. {@code null} for users without a trading account (administrators).
     *
     * @param heldQuantity      shares held, including those reserved by open SELL orders
     * @param availableQuantity shares that can still be sold
     * @param averagePrice      average purchase price (null when nothing is held)
     * @param holdingValue      current value of the shares held in this stock
     * @param totalEquity       cash + value of all holdings
     */
    record Personal(BigDecimal availableCash, BigDecimal totalEquity, long heldQuantity, long availableQuantity,
                    BigDecimal averagePrice, BigDecimal holdingValue) {}

    /**
     * @param limitPrice        the limit price (LIMIT orders only)
     * @param bestBid           best bid in the order book (or the quote's bid), may be null
     * @param bestAsk           best ask in the order book (or the quote's ask), may be null
     * @param changeTodayPercent today's change of the price, may be null
     */
    record Facts(String symbol, Side side, OrderType type, long quantity, BigDecimal limitPrice,
                 BigDecimal bestBid, BigDecimal bestAsk, BigDecimal changeTodayPercent, PriceStatistics stats,
                 Personal personal) {}

    record Result(BigDecimal price, BigDecimal orderValue, List<Point> pros, List<Point> cons) {}

    static Result evaluate(Facts f) {
        PriceStatistics s = f.stats();
        boolean buy = f.side() == Side.BUY;
        BigDecimal price = evaluatedPrice(f);
        BigDecimal value = price.multiply(BigDecimal.valueOf(f.quantity()));
        List<Point> pros = new ArrayList<>();
        List<Point> cons = new ArrayList<>();

        orderTypePoints(f, price, pros, cons);
        if (f.personal() != null) {
            if (buy) {
                buyAccountPoints(f, value, pros, cons);
            } else {
                sellAccountPoints(f, price, pros, cons);
            }
        }
        trendPoints(buy, s, pros, cons);
        rangePoints(buy, s, pros, cons);
        riskPoints(buy, s, pros, cons);
        todayPoints(buy, f.changeTodayPercent(), cons);
        spreadPoint(f, cons);
        if (s.days() < SHORT_HISTORY_DAYS) {
            cons.add(new Point("SHORT_HISTORY", "Little price history",
                    "Only " + s.days() + " days of simulated history are available, so the figures above say less "
                            + "than they would over a full year."));
        }
        return new Result(price, value, pros, cons);
    }

    static BigDecimal evaluatedPrice(Facts f) {
        if (f.type() == OrderType.LIMIT && f.limitPrice() != null) {
            return f.limitPrice();
        }
        BigDecimal best = f.side() == Side.BUY ? f.bestAsk() : f.bestBid();
        return best != null ? best : f.stats().lastPrice();
    }

    // ------------------------------------------------------------------ order type and execution

    private static void orderTypePoints(Facts f, BigDecimal price, List<Point> pros, List<Point> cons) {
        boolean buy = f.side() == Side.BUY;
        if (f.type() == OrderType.MARKET) {
            pros.add(new Point("MARKET_FAST", "Executes immediately",
                    "A market order trades right away at the best prices currently in the order book."));
            cons.add(new Point("MARKET_PRICE_NOT_GUARANTEED", "Price not guaranteed",
                    "A market order accepts whatever the best available prices are. For a large order it can "
                            + "use several price levels, so the average price may be worse than the price you see. "
                            + "A limit order lets you set the maximum (or minimum) price."));
            return;
        }
        BigDecimal opposite = buy ? f.bestAsk() : f.bestBid();
        String bound = buy ? "pay more than " : "sell for less than ";
        if (opposite == null) {
            pros.add(new Point("LIMIT_PRICE_CONTROL", "You control the price",
                    "With a limit order you will never " + bound + inr(price) + " per share."));
            return;
        }
        boolean marketable = buy ? price.compareTo(opposite) >= 0 : price.compareTo(opposite) <= 0;
        if (marketable) {
            pros.add(new Point("LIMIT_LIKELY_FILL", "Likely to execute now",
                    "Your limit " + inr(price) + " reaches the best " + (buy ? "ask" : "bid") + " (" + inr(opposite)
                            + "), so it should trade immediately, and never at a worse price than your limit."));
            return;
        }
        pros.add(new Point("LIMIT_PRICE_CONTROL", "You control the price",
                "With a limit order you will never " + bound + inr(price) + " per share."));
        BigDecimal gap = PriceStatistics.percent(opposite.subtract(price).abs(), opposite);
        if (gap.compareTo(FAR_LIMIT) > 0) {
            cons.add(new Point("LIMIT_MAY_NOT_FILL", "May not execute soon",
                    "Your limit is " + pct(gap) + (buy ? " below the best ask " : " above the best bid ") + "("
                            + inr(opposite) + "). The order waits in the book until the price comes to you, which "
                            + "may take a long time or never happen."));
        }
    }

    // ------------------------------------------------------------------ the user's own account

    private static void buyAccountPoints(Facts f, BigDecimal value, List<Point> pros, List<Point> cons) {
        Personal p = f.personal();
        if (value.compareTo(p.availableCash()) > 0) {
            cons.add(new Point("NOT_ENOUGH_CASH", "Not enough cash",
                    "This order needs about " + inr(value) + " but you have " + inr(p.availableCash())
                            + " available, so it would be rejected. Reduce the quantity."));
            return;
        }
        if (p.availableCash().signum() > 0) {
            BigDecimal share = PriceStatistics.percent(value, p.availableCash());
            if (share.compareTo(LARGE_CASH_SHARE) > 0) {
                cons.add(new Point("LARGE_SHARE_OF_CASH", "Uses most of your cash",
                        "This order uses " + pct(share) + " of your available cash. Beginners usually keep each "
                                + "position small, so one bad trade cannot hurt the whole account."));
            } else if (share.compareTo(SMALL_CASH_SHARE) <= 0) {
                pros.add(new Point("SMALL_POSITION", "Small position size",
                        "It uses only " + pct(share) + " of your available cash, which limits how much one "
                                + "trade can lose."));
            }
        }
        if (p.totalEquity().signum() > 0) {
            BigDecimal after = PriceStatistics.percent(p.holdingValue().add(value), p.totalEquity());
            if (after.compareTo(CONCENTRATED) > 0) {
                cons.add(new Point("CONCENTRATION", "Concentrated in one stock",
                        "After this order about " + pct(after) + " of your portfolio would be in " + f.symbol()
                                + ". If this one stock falls, a large part of your account falls with it."));
            } else if (p.heldQuantity() == 0) {
                pros.add(new Point("DIVERSIFICATION", "Adds a new stock",
                        "You do not hold " + f.symbol() + " yet, so this spreads your money over more companies "
                                + "(diversification)."));
            }
        }
    }

    private static void sellAccountPoints(Facts f, BigDecimal price, List<Point> pros, List<Point> cons) {
        Personal p = f.personal();
        if (f.quantity() > p.availableQuantity()) {
            cons.add(new Point("NOT_ENOUGH_SHARES", "Not enough shares",
                    "You can sell at most " + p.availableQuantity() + " " + f.symbol() + " shares, so this order "
                            + "would be rejected. Short selling (selling shares you do not own) is not allowed."));
            return;
        }
        if (p.averagePrice() != null && p.averagePrice().signum() > 0) {
            BigDecimal pnl = price.subtract(p.averagePrice()).multiply(BigDecimal.valueOf(f.quantity()));
            BigDecimal pnlPct = PriceStatistics.percent(price.subtract(p.averagePrice()), p.averagePrice());
            if (pnl.signum() > 0) {
                pros.add(new Point("LOCKS_IN_PROFIT", "Locks in a profit",
                        "You bought at an average of " + inr(p.averagePrice()) + ". Selling at " + inr(price)
                                + " books a profit of about " + inr(pnl) + " (" + pct(pnlPct) + ")."));
            } else if (pnl.signum() < 0) {
                cons.add(new Point("REALIZES_LOSS", "Books a loss",
                        "You bought at an average of " + inr(p.averagePrice()) + ". Selling at " + inr(price)
                                + " turns a paper loss into a real loss of about " + inr(pnl.negate()) + " ("
                                + pct(pnlPct.negate()) + "). Ask yourself whether your reason for owning it has "
                                + "changed, not only whether the price fell."));
            }
        }
        if (f.quantity() >= p.heldQuantity()) {
            cons.add(new Point("SELLS_EVERYTHING", "Sells your whole position",
                    "You would no longer own " + f.symbol() + ", so you would not benefit if the price rises "
                            + "later."));
        } else {
            pros.add(new Point("PARTIAL_SALE", "Partial sale",
                    "You keep " + (p.heldQuantity() - f.quantity()) + " shares, so you still take part if the "
                            + "price rises, while reducing your risk."));
        }
    }

    // ------------------------------------------------------------------ past prices

    private static void trendPoints(boolean buy, PriceStatistics s, List<Point> pros, List<Point> cons) {
        BigDecimal vs = s.vsSma50Percent();
        if (vs == null) {
            return;
        }
        String caveat = " Trends can reverse at any time.";
        if (vs.compareTo(TREND_PERCENT) > 0) {
            String fact = "The price is " + pct(vs) + " above its 50-day average (" + inr(s.sma50()) + ").";
            if (buy) {
                pros.add(new Point("TREND_UP", "Upward trend", fact + " Over recent weeks buyers have been "
                        + "pushing the price up." + caveat));
            } else {
                cons.add(new Point("SELLING_IN_UPTREND", "Selling during an upward trend", fact + " If the trend "
                        + "continues, you would miss further gains." + caveat));
            }
        } else if (vs.negate().compareTo(TREND_PERCENT) > 0) {
            String fact = "The price is " + pct(vs.negate()) + " below its 50-day average (" + inr(s.sma50()) + ").";
            if (buy) {
                cons.add(new Point("TREND_DOWN", "Downward trend", fact + " Buying while the price is falling is "
                        + "often called \"catching a falling knife\"." + caveat));
            } else {
                pros.add(new Point("SELLING_IN_DOWNTREND", "Exits a downward trend", fact + " Selling limits further "
                        + "losses if the fall continues." + caveat));
            }
        }
    }

    private static void rangePoints(boolean buy, PriceStatistics s, List<Point> pros, List<Point> cons) {
        BigDecimal pos = s.rangePositionPercent();
        if (pos == null || s.days() < SHORT_HISTORY_DAYS) {
            return;
        }
        String range = "Its range over the period is " + inr(s.low52w()) + " to " + inr(s.high52w()) + ".";
        if (pos.compareTo(NEAR_HIGH) >= 0) {
            if (buy) {
                cons.add(new Point("NEAR_HIGH", "Near its highest price", "The price is near the top of its "
                        + "range (" + pct(pos) + " of the way from low to high). " + range + " You pay more than "
                        + "at almost any time in the period."));
            } else {
                pros.add(new Point("SELL_NEAR_HIGH", "Selling near the high", "The price is near the top of its "
                        + "range (" + pct(pos) + " of the way from low to high). " + range));
            }
        } else if (pos.compareTo(NEAR_LOW) <= 0) {
            if (buy) {
                pros.add(new Point("NEAR_LOW", "Near its lowest price", "The price is near the bottom of its "
                        + "range (" + pct(pos) + " of the way from low to high). " + range + " A low price is not "
                        + "automatically a bargain: prices that are falling can keep falling."));
            } else {
                cons.add(new Point("SELL_NEAR_LOW", "Selling near the low", "The price is near the bottom of its "
                        + "range (" + pct(pos) + " of the way from low to high). " + range));
            }
        }
    }

    private static void riskPoints(boolean buy, PriceStatistics s, List<Point> pros, List<Point> cons) {
        BigDecimal vol = s.volatilityPercent();
        if (vol != null) {
            if (vol.compareTo(HIGH_VOLATILITY) > 0) {
                cons.add(new Point("HIGH_VOLATILITY", "Large price swings", "Its volatility is " + pct(vol)
                        + " a year (based on the last 30 days). The price can move a lot in a short time, "
                        + "in either direction."));
            } else if (buy && vol.compareTo(LOW_VOLATILITY) < 0) {
                pros.add(new Point("LOW_VOLATILITY", "Relatively steady price", "Its volatility is " + pct(vol)
                        + " a year (based on the last 30 days), which is calm compared with most shares."));
            }
        }
        BigDecimal dd = s.maxDrawdownPercent();
        if (buy && dd != null && dd.compareTo(BIG_DRAWDOWN) > 0) {
            cons.add(new Point("BIG_DRAWDOWN", "Has fallen sharply before", "In the period it fell as much as "
                    + pct(dd) + " from a peak. A similar fall could happen again after you buy."));
        }
    }

    private static void todayPoints(boolean buy, BigDecimal change, List<Point> cons) {
        if (change == null) {
            return;
        }
        if (buy && change.compareTo(SHARP_MOVE_TODAY) > 0) {
            cons.add(new Point("CHASING", "Already up sharply today", "The price is up " + pct(change) + " today. "
                    + "Buying right after a jump (\"chasing\") is a common beginner mistake: sharp moves are "
                    + "often partly reversed."));
        } else if (!buy && change.negate().compareTo(SHARP_MOVE_TODAY) > 0) {
            cons.add(new Point("PANIC_SELLING", "Down sharply today", "The price is down " + pct(change.negate())
                    + " today. Selling right after a sharp fall can lock in a loss caused by panic rather than by "
                    + "a real change in the company."));
        }
    }

    private static void spreadPoint(Facts f, List<Point> cons) {
        if (f.bestBid() == null || f.bestAsk() == null) {
            return;
        }
        BigDecimal mid = f.bestBid().add(f.bestAsk()).divide(BigDecimal.TWO, PriceStatistics.MC);
        if (mid.signum() <= 0) {
            return;
        }
        BigDecimal spread = PriceStatistics.percent(f.bestAsk().subtract(f.bestBid()), mid);
        if (spread.compareTo(WIDE_SPREAD) > 0) {
            cons.add(new Point("WIDE_SPREAD", "Wide bid-ask gap", "The best buyer offers " + inr(f.bestBid())
                    + " and the best seller asks " + inr(f.bestAsk()) + " (a " + pct(spread) + " gap). Buying and "
                    + "selling straight away would lose about that much."));
        }
    }

    // ------------------------------------------------------------------ formatting

    /** Indian-style rupee amount with 2 decimals, e.g. {@code ₹1,23,456.70}. */
    static String inr(BigDecimal amount) {
        BigDecimal v = amount.setScale(2, RoundingMode.HALF_EVEN);
        String sign = v.signum() < 0 ? "-" : "";
        String plain = v.abs().toPlainString();
        String whole = plain.substring(0, plain.indexOf('.'));
        String fraction = plain.substring(plain.indexOf('.'));
        StringBuilder grouped = new StringBuilder();
        if (whole.length() <= 3) {
            grouped.append(whole);
        } else {
            String head = whole.substring(0, whole.length() - 3);
            String tail = whole.substring(whole.length() - 3);
            int first = head.length() % 2 == 0 ? 2 : 1;
            grouped.append(head, 0, first);
            for (int i = first; i < head.length(); i += 2) {
                grouped.append(',').append(head, i, i + 2);
            }
            grouped.append(',').append(tail);
        }
        return sign + "₹" + grouped + fraction;
    }

    static String pct(BigDecimal percent) {
        return percent.setScale(2, RoundingMode.HALF_EVEN).toPlainString() + "%";
    }
}
