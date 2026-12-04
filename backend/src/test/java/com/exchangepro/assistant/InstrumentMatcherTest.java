package com.exchangepro.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.assistant.InstrumentMatcher.Instrument;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class InstrumentMatcherTest {

    private static final InstrumentMatcher MATCHER = new InstrumentMatcher(List.of(
            new Instrument("TCS", "Tata Consultancy Services Ltd"),
            new Instrument("TATASTEEL", "Tata Steel Ltd"),
            new Instrument("INFY", "Infosys Ltd"),
            new Instrument("SBIN", "State Bank of India"),
            new Instrument("HDFCBANK", "HDFC Bank Ltd"),
            new Instrument("M&M", "Mahindra & Mahindra Ltd"),
            new Instrument("TECHM", "Tech Mahindra Ltd"),
            new Instrument("POWERGRID", "Power Grid Corporation of India Ltd"),
            new Instrument("DRREDDY", "Dr. Reddy's Laboratories Ltd"),
            new Instrument("BHARTIARTL", "Bharti Airtel Ltd")));

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            "tell me about TCS                          | TCS",
            "how volatile is tcs                        | TCS",
            "Tata Consultancy Services price            | TCS",
            "what about tata steel                      | TATASTEEL",
            "is infosys risky                           | INFY",
            "show me State Bank of India                | SBIN",
            "sbi share                                  | SBIN",
            "M&M stock                                  | M&M",
            "tech mahindra history                      | TECHM",
            "power grid trend                           | POWERGRID",
            "dr reddy's chart                           | DRREDDY",
            "airtel                                     | BHARTIARTL",
    })
    void findsTheInstrumentAQuestionIsAbout(String question, String symbol) {
        assertThat(MATCHER.find(question)).contains(symbol);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "what is a bank", "how does power work in the market", "tata group", "mahindra", "what is a limit order",
            "is it a good idea to buy steel companies"})
    void ordinaryOrAmbiguousWordsDoNotPickACompany(String question) {
        assertThat(MATCHER.find(question)).isEmpty();
    }
}
