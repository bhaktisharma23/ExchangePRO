package com.exchangepro.assistant;

import com.exchangepro.auth.CurrentUserId;
import com.exchangepro.matching.OrderType;
import com.exchangepro.orderbook.Side;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The beginner's assistant: pros and cons of an intended order, and answers to stock-market questions. Signed-in
 * users only. No language model is involved; see {@link AssistantService} and {@link TradeInsightRules}.
 */
@RestController
@RequestMapping("/api/v1/assistant")
@Tag(name = "Assistant")
@SecurityRequirement(name = "bearerAuth")
public class AssistantController {

    private final TradeInsightService insights;
    private final AssistantService assistant;

    public AssistantController(TradeInsightService insights, AssistantService assistant) {
        this.insights = insights;
        this.assistant = assistant;
    }

    public record AskRequest(@Size(max = AssistantService.MAX_QUESTION_LENGTH) String question,
                             @Size(max = 64) String topicId) {}

    public record TopicsResponse(List<AssistantService.TopicRef> starters, List<AssistantService.TopicRef> all,
                                 String disclaimer) {}

    @GetMapping("/trade-insight")
    @Operation(summary = "Pros and cons of an intended order, from SIMULATED price history and the user's account")
    public TradeInsight tradeInsight(@CurrentUserId UUID userId,
                                     @RequestParam String symbol,
                                     @RequestParam Side side,
                                     @RequestParam OrderType type,
                                     @RequestParam long quantity,
                                     @RequestParam(required = false) BigDecimal limitPrice) {
        return insights.insight(userId, symbol, side, type, quantity, limitPrice);
    }

    @PostMapping("/ask")
    @Operation(summary = "Answer a stock-market question from the built-in guide or SIMULATED market data")
    public AssistantService.Answer ask(@Valid @RequestBody AskRequest request) {
        return assistant.ask(request.question(), request.topicId());
    }

    @GetMapping("/topics")
    @Operation(summary = "Topics of the built-in beginner guide")
    public TopicsResponse topics() {
        return new TopicsResponse(assistant.starterTopics(), assistant.topics(), AssistantService.DISCLAIMER);
    }
}
