package com.exchangepro.assistant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Finds which instrument a question is about: by symbol ("TCS", "M&M"), by company name ("Tata Consultancy
 * Services"), by a distinctive word of the name ("Infosys") or by a common short name ("SBI", "Airtel").
 *
 * <p>Deliberately conservative: a name word is used only if no other instrument's name contains it and it is not
 * an ordinary word (so "bank" or "power" never pick a company).
 */
final class InstrumentMatcher {

    /** A tradable instrument: its symbol and company name. */
    record Instrument(String symbol, String name) {}

    /** Common short names people use; only applied when the symbol exists. */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("sbi", "SBIN"),
            Map.entry("airtel", "BHARTIARTL"),
            Map.entry("hul", "HINDUNILVR"),
            Map.entry("l&t", "LT"),
            Map.entry("sun pharma", "SUNPHARMA"),
            Map.entry("hcl", "HCLTECH"),
            Map.entry("dr reddy", "DRREDDY"),
            Map.entry("dr reddys", "DRREDDY"),
            Map.entry("divis", "DIVISLAB"),
            Map.entry("hero honda", "HEROMOTOCO"),
            Map.entry("royal enfield", "EICHERMOT"),
            Map.entry("ultratech", "ULTRACEMCO"),
            Map.entry("nestle", "NESTLEIND"),
            Map.entry("apollo", "APOLLOHOSP"),
            Map.entry("indusind", "INDUSINDBK"));

    private static final Set<String> ORDINARY_WORDS = Set.of(
            "power", "state", "bank", "india", "steel", "motors", "life", "finance", "industries", "enterprises",
            "company", "limited", "services", "technologies", "hospitals", "products", "cement", "paints", "ports",
            "consumer", "corporation", "natural", "special", "economic", "zone", "laboratories", "pharmaceutical",
            "asian", "oil", "gas", "coal", "titan", "sun");

    private final Map<String, String> bySymbol = new HashMap<>();
    /** Normalized phrase (full name, unique two-word prefix, unique word, alias) to symbol; longest first. */
    private final Map<String, String> byPhrase = new LinkedHashMap<>();

    InstrumentMatcher(List<Instrument> instruments) {
        Map<String, Integer> wordUse = new HashMap<>();
        Map<String, Integer> prefixUse = new HashMap<>();
        for (Instrument i : instruments) {
            List<String> words = nameWords(i.name());
            words.stream().distinct().forEach(w -> wordUse.merge(w, 1, Integer::sum));
            if (words.size() >= 2) {
                prefixUse.merge(words.get(0) + " " + words.get(1), 1, Integer::sum);
            }
        }
        Map<String, String> phrases = new HashMap<>();
        for (Instrument i : instruments) {
            bySymbol.put(i.symbol().toUpperCase(Locale.ROOT), i.symbol());
            List<String> words = nameWords(i.name());
            if (!words.isEmpty()) {
                phrases.put(String.join(" ", words), i.symbol());
            }
            if (words.size() >= 2) {
                String prefix = words.get(0) + " " + words.get(1);
                if (prefixUse.get(prefix) == 1) {
                    phrases.put(prefix, i.symbol());
                }
            }
            for (String w : words) {
                if (w.length() >= 5 && wordUse.get(w) == 1 && !ORDINARY_WORDS.contains(w)) {
                    phrases.put(w, i.symbol());
                }
            }
        }
        ALIASES.forEach((alias, symbol) -> {
            if (bySymbol.containsKey(symbol)) {
                phrases.put(KnowledgeBase.normalize(alias), symbol);
            }
        });
        phrases.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getKey().length(), a.getKey().length()))
                .forEach(e -> byPhrase.put(e.getKey(), e.getValue()));
    }

    /** The first instrument mentioned in the question, if any. */
    Optional<String> find(String question) {
        for (String token : question.toUpperCase(Locale.ROOT).split("[^A-Z0-9&-]+")) {
            String symbol = bySymbol.get(token);
            if (symbol != null) {
                return Optional.of(symbol);
            }
        }
        String q = " " + KnowledgeBase.normalize(question) + " ";
        for (Map.Entry<String, String> e : byPhrase.entrySet()) {
            if (q.contains(" " + e.getKey() + " ")) {
                return Optional.of(e.getValue());
            }
        }
        return Optional.empty();
    }

    /** Words of a company name without "Ltd"/"Limited" and possessives. */
    static List<String> nameWords(String name) {
        List<String> words = new ArrayList<>();
        for (String w : KnowledgeBase.normalize(name).split(" ")) {
            if (!w.isEmpty() && !w.equals("ltd") && !w.equals("limited") && !w.equals("of") && !w.equals("and")
                    && !w.equals("&")) {
                words.add(w);
            }
        }
        return words;
    }
}
