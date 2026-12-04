package com.exchangepro.assistant;

import static com.exchangepro.assistant.TradeInsightRules.inr;
import static com.exchangepro.assistant.TradeInsightRules.pct;

import com.exchangepro.assistant.KnowledgeBase.Match;
import com.exchangepro.assistant.KnowledgeBase.Topic;
import com.exchangepro.common.error.ErrorCode;
import com.exchangepro.common.error.ExchangeProException;
import com.exchangepro.common.error.ResourceNotFoundException;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.marketdata.MarketDataSource;
import com.exchangepro.marketdata.MarketResponses.QuoteEnvelope;
import com.exchangepro.marketdata.QuoteResponse;
import com.exchangepro.marketdata.MarketDataService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Answers beginners' questions without a language model, so every answer is either hand-written and reviewed
 * (the knowledge base) or calculated from the application's own data. When it does not know, it says so.
 */
@Service
public class AssistantService {

    public static final int MAX_QUESTION_LENGTH = 500;

    /** What an answer is based on. */
    public enum Kind {
        /** a topic of the built-in guide */
        KNOWLEDGE,
        /** figures calculated from an instrument's SIMULATED prices */
        MARKET_DATA,
        /** a request for a prediction or a recommendation, which the assistant does not give */
        GUIDANCE,
        /** nothing in the guide matched well enough */
        NOT_FOUND
    }

    public record TopicRef(String id, String title, String category) {
        static TopicRef of(Topic t) {
            return new TopicRef(t.id(), t.title(), t.category());
        }
    }

    /**
     * @param symbol the instrument the answer is about, if any
     * @param source where market figures come from (present only when the answer contains market figures)
     */
    public record Answer(Kind kind, String title, String answer, List<TopicRef> related, String symbol,
                         MarketDataSource source, String disclaimer) {}

    public static final String DISCLAIMER = "This assistant is not 100% accurate and is not financial advice. "
            + "Its answers come from a built-in beginner guide and from SIMULATED prices; it does not predict "
            + "prices. Verify important information from official sources.";

    private static final Pattern ADVICE = Pattern.compile(String.join("|",
            "\\bshould i (buy|sell|invest|hold|exit|keep|purchase|book)\\b",
            "\\bbuy or sell\\b", "\\bsell or (hold|keep)\\b",
            "\\bwhich (stock|share|company|one) (should|to|is best|is the best|will)\\b",
            "\\bbest (stock|share|stocks|shares)\\b",
            "\\bwill (it|the price|the stock|the share|[a-z&]+ (stock|share|price)) (go up|go down|rise|fall|increase|"
                    + "decrease|crash|recover|grow)\\b",
            "\\bwill [a-z&]+ (go up|go down|rise|fall|crash|recover)\\b",
            "\\b(predict|prediction|forecast|target price|price target|sure shot|multibagger)\\b",
            "\\b(stock|share) tips?\\b",
            "\\brecommend (a |any |some |me )?(good )?(stock|share|company|companies|stocks|shares)\\b",
            "\\bwhen (should i|to) (buy|sell)\\b",
            "\\b(is|are) [a-z& ]{1,40} (a )?good (buy|investment|stock|share|time to buy|time to sell)\\b",
            "\\bgood time to (buy|sell|invest)\\b"));

    private static final List<String> STARTER_TOPICS = List.of(
            "how-to-use-app", "market-vs-limit", "beginner-mistakes", "diversification", "assistant-how");

    private final KnowledgeBase knowledge;
    private final InstrumentService instruments;
    private final MarketDataService marketData;
    private final TradeInsightService insights;
    private volatile InstrumentMatcher matcher;

    public AssistantService(ObjectMapper mapper, InstrumentService instruments, MarketDataService marketData,
                            TradeInsightService insights) {
        this.knowledge = KnowledgeBase.load(mapper); // fails at startup if the guide is broken
        this.instruments = instruments;
        this.marketData = marketData;
        this.insights = insights;
    }

    public List<TopicRef> topics() {
        return knowledge.topics().stream().map(TopicRef::of).toList();
    }

    public List<TopicRef> starterTopics() {
        return STARTER_TOPICS.stream().map(id -> TopicRef.of(knowledge.topic(id).orElseThrow())).toList();
    }

    public Answer ask(String question, String topicId) {
        if (topicId != null && !topicId.isBlank()) {
            Topic t = knowledge.topic(topicId)
                    .orElseThrow(() -> new ResourceNotFoundException("Assistant topic", topicId));
            return knowledgeAnswer(t);
        }
        if (question == null || question.isBlank()) {
            throw new ExchangeProException(ErrorCode.VALIDATION_FAILED, "Ask a question or choose a topic");
        }
        String q = question.strip();
        if (q.length() > MAX_QUESTION_LENGTH) {
            throw new ExchangeProException(ErrorCode.VALIDATION_FAILED,
                    "A question can be at most " + MAX_QUESTION_LENGTH + " characters");
        }
        Optional<String> symbol = matcher().find(q);
        if (isAdviceRequest(q)) {
            return guidanceAnswer(symbol.flatMap(this::marketFacts).orElse(null), symbol.orElse(null));
        }
        if (symbol.isPresent()) {
            Optional<MarketFacts> facts = marketFacts(symbol.get());
            if (facts.isPresent()) {
                return marketAnswer(facts.get(), q);
            }
        }
        return knowledge.best(q).map(m -> knowledgeAnswer(m.topic()))
                .orElseGet(() -> notFound(knowledge.search(q)));
    }

    static boolean isAdviceRequest(String question) {
        return ADVICE.matcher(KnowledgeBase.normalize(question)).find();
    }

    // ------------------------------------------------------------------ answers

    private Answer knowledgeAnswer(Topic t) {
        List<TopicRef> related = t.related().stream()
                .map(id -> TopicRef.of(knowledge.topic(id).orElseThrow())).toList();
        return new Answer(Kind.KNOWLEDGE, t.title(), t.answer(), related, null, null, DISCLAIMER);
    }

    private Answer notFound(List<Match> partial) {
        List<TopicRef> suggestions = partial.stream().limit(3).map(m -> TopicRef.of(m.topic())).toList();
        if (suggestions.isEmpty()) {
            suggestions = starterTopics();
        }
        String text = "Sorry, I don't have a reliable answer to that. I only answer from a built-in beginner guide "
                + "and from this app's SIMULATED market data, and I would rather say \"I don't know\" than guess.\n\n"
                + "Try rephrasing with a key term (for example \"limit order\", \"volatility\" or \"P/E ratio\"), "
                + "name a share (for example \"tell me about TCS\"), or pick one of the topics below.";
        return new Answer(Kind.NOT_FOUND, "I don't know that yet", text, suggestions, null, null, DISCLAIMER);
    }

    private Answer guidanceAnswer(MarketFacts facts, String symbol) {
        StringBuilder text = new StringBuilder();
        text.append("I can't tell you what to buy or sell, or predict where a price will go: nobody can do that "
                + "reliably, and anyone who promises it is a warning sign.\n\n"
                + "What I can do is help you decide for yourself:\n"
                + "- In the order ticket, press \"Pros & cons\": I list the points for and against that exact "
                + "order, based on past prices and your own account.\n"
                + "- Ask yourself why you want this share, how much you could lose, and when you would sell.\n"
                + "- Keep each position small and spread your money over several companies.");
        if (facts != null) {
            text.append("\n\nHere is what the SIMULATED price history of ").append(facts.symbol())
                    .append(" shows:\n").append(facts.summary());
        }
        List<TopicRef> related = List.of("how-to-research", "beginner-mistakes", "position-sizing").stream()
                .map(id -> TopicRef.of(knowledge.topic(id).orElseThrow())).toList();
        return new Answer(Kind.GUIDANCE, "I can't predict prices or pick shares", text.toString(), related, symbol,
                facts != null ? facts.source() : null, DISCLAIMER);
    }

    private Answer marketAnswer(MarketFacts facts, String question) {
        String text = facts.headline() + "\n\nWhat its SIMULATED price history shows:\n" + facts.summary()
                + "\n\nThese figures describe the past of simulated prices; they do not predict what happens next. "
                + "For a specific order, press \"Pros & cons\" in the order ticket.";
        List<TopicRef> related = new ArrayList<>();
        knowledge.search(question).stream().limit(2).forEach(m -> related.add(TopicRef.of(m.topic())));
        for (String id : List.of("volatility", "trend", "range-52w", "drawdown")) {
            if (related.size() >= 3) {
                break;
            }
            Topic t = knowledge.topic(id).orElseThrow();
            if (related.stream().noneMatch(r -> r.id().equals(id))) {
                related.add(TopicRef.of(t));
            }
        }
        return new Answer(Kind.MARKET_DATA, facts.name() + " (" + facts.symbol() + ")", text, related,
                facts.symbol(), facts.source(), DISCLAIMER);
    }

    // ------------------------------------------------------------------ market figures

    private record MarketFacts(String symbol, String name, String headline, String summary,
                               MarketDataSource source) {}

    private Optional<MarketFacts> marketFacts(String symbol) {
        QuoteEnvelope envelope;
        try {
            envelope = marketData.quote(symbol);
        } catch (ExchangeProException e) {
            return Optional.empty(); // no price yet: fall back to the guide
        }
        QuoteResponse quote = envelope.quote();
        PriceStatistics s = insights.statistics(symbol, quote.lastPrice());
        String headline = quote.name() + " (" + symbol + "), " + envelope.source().label() + ": last price "
                + inr(quote.lastPrice()) + (quote.changePercent() != null
                        ? " (" + signed(quote.changePercent()) + " today)." : ".");
        List<String> lines = new ArrayList<>();
        lines.add("- Period covered: " + s.days() + " days");
        lines.add("- Range: " + inr(s.low52w()) + " to " + inr(s.high52w()) + "; the price is "
                + pct(s.rangePositionPercent()) + " of the way from the low to the high");
        StringBuilder changes = new StringBuilder();
        appendChange(changes, "30 days", s.change30dPercent());
        appendChange(changes, "90 days", s.change90dPercent());
        appendChange(changes, "1 year", s.change365dPercent());
        if (!changes.isEmpty()) {
            lines.add("- Price change: " + changes);
        }
        if (s.sma50() != null) {
            lines.add("- 50-day average: " + inr(s.sma50()) + " (the price is " + pct(s.vsSma50Percent().abs())
                    + (s.vsSma50Percent().signum() >= 0 ? " above" : " below") + " it)");
        }
        if (s.volatilityPercent() != null) {
            lines.add("- Volatility: " + pct(s.volatilityPercent()) + " a year (last 30 days)");
        }
        lines.add("- Largest fall from a peak: " + pct(s.maxDrawdownPercent()));
        if (s.upDays30Percent() != null) {
            lines.add("- Days that closed higher, last 30 days: " + pct(s.upDays30Percent()));
        }
        return Optional.of(new MarketFacts(symbol, quote.name(), headline, String.join("\n", lines),
                envelope.source()));
    }

    private static void appendChange(StringBuilder out, String label, BigDecimal value) {
        if (value == null) {
            return;
        }
        if (!out.isEmpty()) {
            out.append(", ");
        }
        out.append(signed(value)).append(" over ").append(label);
    }

    private static String signed(BigDecimal percent) {
        return (percent.signum() > 0 ? "+" : "") + pct(percent);
    }

    private InstrumentMatcher matcher() {
        InstrumentMatcher m = matcher;
        if (m == null) {
            m = new InstrumentMatcher(instruments.activeInstruments().stream()
                    .map(i -> new InstrumentMatcher.Instrument(i.symbol(), i.name())).toList());
            matcher = m;
        }
        return m;
    }
}
