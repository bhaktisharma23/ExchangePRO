package com.exchangepro.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Requests for predictions or picks are recognised (and answered with guidance, never with a pick). */
class AdviceDetectionTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Should I buy TCS?", "should i sell infosys now", "buy or sell reliance?", "which stock should I buy",
            "what is the best stock", "will TCS go up tomorrow", "will it crash", "can you predict the price",
            "give me a stock tip", "is reliance a good investment", "is now a good time to buy",
            "recommend a good stock", "what is the target price of ITC", "when should i sell"})
    void predictionAndPickRequestsAreRecognised(String question) {
        assertThat(AssistantService.isAdviceRequest(question)).as(question).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "what is a limit order", "tips for beginners", "how should I diversify", "what is the 52 week high",
            "tell me about TCS", "how do I buy a stock in this app", "why did the price fall",
            "how much money should I put in one stock"})
    void ordinaryQuestionsAreNotTreatedAsAdviceRequests(String question) {
        assertThat(AssistantService.isAdviceRequest(question)).as(question).isFalse();
    }
}
