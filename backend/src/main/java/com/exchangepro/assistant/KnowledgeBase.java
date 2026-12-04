package com.exchangepro.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The assistant's hand-written beginner guide ({@code assistant/knowledge-base.json}) and a small, deterministic
 * search over it.
 *
 * <p>Scoring (integers only): a keyword phrase that appears in the question as whole words scores 3 points per
 * meaningful word in the phrase; every question word found among a topic's keywords scores 2 if the word is rare
 * (used by at most 2 topics) and 1 otherwise. A topic is used as the answer only above {@link #MIN_SCORE}; below
 * that the assistant says it does not know instead of guessing.
 */
public final class KnowledgeBase {

    public static final String RESOURCE = "assistant/knowledge-base.json";
    /** Lowest score accepted as an answer. */
    static final int MIN_SCORE = 3;

    private static final Set<String> STOPWORDS = Set.of(
            "a", "an", "the", "is", "are", "was", "were", "be", "been", "am", "to", "of", "in", "on", "for", "and",
            "or", "i", "me", "my", "you", "your", "it", "its", "this", "that", "these", "those", "what", "whats",
            "how", "why", "when", "who", "do", "does", "did", "can", "could", "should", "would", "will", "about",
            "with", "at", "by", "from", "as", "if", "so", "than", "then", "there", "tell", "explain", "mean",
            "meaning", "please", "which", "much", "many", "get", "give", "we", "us", "our", "have", "has", "had",
            "some", "any", "into", "up", "down", "out", "just", "also", "very", "know", "want", "need",
            "like", "difference", "between", "vs", "versus");

    public record Topic(String id, String category, String title, List<String> keywords, String answer,
                        List<String> related) {}

    public record Match(Topic topic, int score) {}

    private record Indexed(Topic topic, List<String> phrases, Set<String> tokens) {}

    record File(int version, List<Topic> topics) {}

    private final Map<String, Topic> byId;
    private final List<Indexed> index;
    private final Map<String, Integer> documentFrequency;

    KnowledgeBase(List<Topic> topics) {
        Map<String, Topic> ids = new LinkedHashMap<>();
        for (Topic t : topics) {
            if (ids.put(t.id(), t) != null) {
                throw new IllegalStateException("Duplicate knowledge-base topic id: " + t.id());
            }
        }
        for (Topic t : topics) {
            for (String r : t.related()) {
                if (!ids.containsKey(r)) {
                    throw new IllegalStateException("Topic " + t.id() + " refers to unknown topic " + r);
                }
            }
        }
        this.byId = ids;
        this.index = new ArrayList<>();
        this.documentFrequency = new HashMap<>();
        for (Topic t : topics) {
            List<String> phrases = new ArrayList<>();
            Set<String> tokens = new HashSet<>();
            List<String> sources = new ArrayList<>(t.keywords());
            sources.add(t.title());
            for (String s : sources) {
                String phrase = stemmedText(s);
                if (!phrase.isBlank()) {
                    phrases.add(phrase);
                }
                tokens.addAll(meaningfulTokens(s));
            }
            index.add(new Indexed(t, phrases, tokens));
            tokens.forEach(tok -> documentFrequency.merge(tok, 1, Integer::sum));
        }
    }

    public static KnowledgeBase load(ObjectMapper mapper) {
        try (InputStream in = KnowledgeBase.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + RESOURCE);
            }
            return new KnowledgeBase(mapper.readValue(in, File.class).topics());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + RESOURCE, e);
        }
    }

    public List<Topic> topics() {
        return List.copyOf(byId.values());
    }

    public Optional<Topic> topic(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** All topics with a positive score, best first (ties keep the guide's order). */
    public List<Match> search(String question) {
        String q = " " + stemmedText(question) + " ";
        Set<String> questionTokens = new LinkedHashSet<>(meaningfulTokens(question));
        List<Match> matches = new ArrayList<>();
        for (Indexed entry : index) {
            int score = 0;
            for (String phrase : entry.phrases()) {
                if (q.contains(" " + phrase + " ")) {
                    score += 3 * Math.max(1, meaningfulTokens(phrase).size());
                }
            }
            for (String token : questionTokens) {
                if (entry.tokens().contains(token)) {
                    score += documentFrequency.getOrDefault(token, 0) <= 2 ? 2 : 1;
                }
            }
            if (score > 0) {
                matches.add(new Match(entry.topic(), score));
            }
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed()); // stable: ties keep the guide's order
        return matches;
    }

    /** The best answer, or empty when nothing scores at least {@link #MIN_SCORE}. */
    public Optional<Match> best(String question) {
        List<Match> matches = search(question);
        return matches.isEmpty() || matches.get(0).score() < MIN_SCORE ? Optional.empty()
                : Optional.of(matches.get(0));
    }

    // ------------------------------------------------------------------ text normalization

    /** Lower case; letters, digits and the symbols {@code & + /} kept; everything else becomes a space. */
    static String normalize(String text) {
        String lower = text.toLowerCase(Locale.ROOT).replace("'", "").replace("’", "");
        StringBuilder out = new StringBuilder(lower.length());
        for (char c : lower.toCharArray()) {
            boolean keep = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '&' || c == '+' || c == '/';
            out.append(keep ? c : ' ');
        }
        return out.toString().trim().replaceAll("\\s+", " ");
    }

    /** The normalized text with every word stemmed (stopwords kept), for whole-phrase matching. */
    static String stemmedText(String text) {
        List<String> words = new ArrayList<>();
        for (String t : normalize(text).split(" ")) {
            if (!t.isEmpty()) {
                words.add(stem(t));
            }
        }
        return String.join(" ", words);
    }

    static List<String> meaningfulTokens(String text) {
        List<String> tokens = new ArrayList<>();
        for (String t : normalize(text).split(" ")) {
            if (!t.isEmpty() && !STOPWORDS.contains(t)) {
                tokens.add(stem(t));
            }
        }
        return tokens;
    }

    /** Minimal English stemming so that "orders" matches "order" and "companies" matches "company". */
    static String stem(String token) {
        if (token.length() > 4 && token.endsWith("ies")) {
            return token.substring(0, token.length() - 3) + "y";
        }
        if (token.length() > 3 && token.endsWith("s") && !token.endsWith("ss")) {
            return token.substring(0, token.length() - 1);
        }
        return token;
    }
}
