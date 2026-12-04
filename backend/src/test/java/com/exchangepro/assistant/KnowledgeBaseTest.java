package com.exchangepro.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.exchangepro.assistant.KnowledgeBase.Topic;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class KnowledgeBaseTest {

    private static final KnowledgeBase KB = KnowledgeBase.load(new ObjectMapper());

    @Test
    void theGuideLoadsAndEveryTopicIsComplete() {
        List<Topic> topics = KB.topics();
        assertThat(topics).hasSizeGreaterThanOrEqualTo(50);
        assertThat(topics).allSatisfy(t -> {
            assertThat(t.id()).matches("[a-z0-9-]+");
            assertThat(t.title()).isNotBlank();
            assertThat(t.category()).isNotBlank();
            assertThat(t.keywords()).isNotEmpty();
            assertThat(t.answer()).hasSizeGreaterThan(150);
            assertThat(t.related()).isNotEmpty().doesNotContain(t.id());
        });
    }

    @Test
    void brokenGuidesAreRefusedAtStartup() {
        Topic a = new Topic("a", "C", "A", List.of("a"), "text", List.of("missing"));
        assertThatThrownBy(() -> new KnowledgeBase(List.of(a))).hasMessageContaining("unknown topic missing");
        Topic b = new Topic("b", "C", "B", List.of("b"), "text", List.of());
        assertThatThrownBy(() -> new KnowledgeBase(List.of(b, b))).hasMessageContaining("Duplicate");
    }

    /** Realistic beginner questions, worded differently from the guide's titles. */
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            "What is a share?                                          | what-is-stock",
            "what does owning a stock mean                             | what-is-stock",
            "What is NSE?                                              | stock-exchange",
            "why do prices go up and down                              | how-prices-move",
            "why did the price fall today                              | how-prices-move",
            "what is the bid ask spread                                | bid-ask-spread",
            "what is the order book                                    | order-book",
            "what is market depth                                      | order-book",
            "What is a market order?                                   | market-order",
            "explain limit orders                                      | limit-order",
            "difference between market and limit order                 | market-vs-limit",
            "my order is partially filled, what does it mean           | partial-fill",
            "how does the matching engine work                         | price-time-priority",
            "what is tick size                                         | tick-lot-size",
            "how do I cancel my order                                  | cancel-order",
            "why is my money blocked                                   | reserved-cash",
            "why was my order rejected                                 | order-rejected",
            "insufficient funds                                        | order-rejected",
            "can I short sell                                          | short-selling",
            "how is my average price calculated                        | average-price",
            "what is unrealized profit                                 | realized-unrealized-pnl",
            "what is P&L                                               | realized-unrealized-pnl",
            "what is my total equity                                   | portfolio-equity",
            "how should I diversify                                    | diversification",
            "how much money should I put in one stock                  | position-sizing",
            "what is a stop loss                                       | stop-loss",
            "what does volatility mean                                 | volatility",
            "what is max drawdown                                      | drawdown",
            "what is the 50 day moving average                         | moving-average",
            "what is the 52 week high                                  | range-52w",
            "what is a downtrend                                       | trend",
            "how to read candlestick charts                            | candlestick",
            "what is trading volume                                    | volume",
            "what does liquidity mean                                  | liquidity",
            "what is market capitalization                             | market-cap",
            "what is a good P/E ratio                                  | pe-ratio",
            "what is EPS                                               | pe-ratio",
            "how do dividends work                                     | dividend",
            "what is nifty 50                                          | index",
            "what is sensex                                            | index",
            "what is a bear market                                     | bull-bear",
            "how does an IPO work                                      | ipo",
            "is intraday trading good for beginners                    | investing-vs-trading",
            "how does compounding work                                 | compounding",
            "what mistakes do beginners make                           | beginner-mistakes",
            "tips for beginners                                        | beginner-mistakes",
            "how do I control fear and greed                           | emotions-fomo",
            "is averaging down a good idea                             | averaging-down",
            "can I lose all my money                                   | risk-return",
            "what is SEBI                                              | sebi-regulator",
            "how do I open a demat account                             | demat-account",
            "when will I get my shares after buying                    | settlement-t1",
            "what are the market timings in india                      | market-hours",
            "what is upper circuit                                     | circuit-limits",
            "how much tax on short term capital gains                  | taxes",
            "what brokerage charges are there                          | brokerage-fees",
            "what is a SIP in mutual funds                             | mutual-funds-etf",
            "how do I research a company                               | how-to-research",
            "why practice with virtual money                           | paper-trading",
            "are these real prices                                     | simulated-data",
            "who is selling to me                                      | market-maker",
            "how do I buy a stock in this app                          | how-to-use-app",
            "how does the leaderboard work                             | leaderboard",
            "how accurate are you                                      | assistant-how",
    })
    void beginnerQuestionsFindTheRightTopic(String question, String expectedTopic) {
        assertThat(KB.best(question)).as(question).isPresent();
        assertThat(KB.best(question).orElseThrow().topic().id()).as(question).isEqualTo(expectedTopic);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"what is the weather in delhi", "xyz qwerty", "who won the cricket match"})
    void unrelatedQuestionsAreNotAnsweredByGuessing(String question) {
        assertThat(KB.best(question)).as(question).isEmpty();
    }

    @Test
    void normalizationKeepsTradingSymbolsAndStemsPlurals() {
        assertThat(KnowledgeBase.normalize("What's the P/E of M&M? (T+1)")).isEqualTo("whats the p/e of m&m t+1");
        assertThat(KnowledgeBase.stem("orders")).isEqualTo("order");
        assertThat(KnowledgeBase.stem("companies")).isEqualTo("company");
        assertThat(KnowledgeBase.stem("loss")).isEqualTo("loss");
    }
}
