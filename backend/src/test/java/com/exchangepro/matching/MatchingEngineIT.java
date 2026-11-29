package com.exchangepro.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.orderbook.Side;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** The engine as wired by Spring: one engine per active instrument from the real (migrated) database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@org.springframework.context.annotation.Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
class MatchingEngineIT {

    @Autowired
    private MatchingEngineService matchingEngine;

    @Test
    void startsWithAnEngineForEverySeededInstrument() {
        assertThat(matchingEngine.isRunning()).isTrue();
        assertThat(matchingEngine.symbols()).hasSize(43).contains("RELIANCE", "TCS", "M&M");
    }

    @Test
    void matchesOrdersUsingTheInstrumentsRealRules() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        matchingEngine.submit(OrderRequest.limit(seller, "INFY", Side.SELL, 10, "1500.05")).get(5, TimeUnit.SECONDS);

        MatchResult buy = matchingEngine.submit(OrderRequest.limit(buyer, "INFY", Side.BUY, 4, "1500.10"))
                .get(5, TimeUnit.SECONDS);
        MatchResult offTick = matchingEngine.submit(OrderRequest.limit(buyer, "INFY", Side.BUY, 1, "1500.07"))
                .get(5, TimeUnit.SECONDS);

        assertThat(buy.status()).isEqualTo(OrderStatus.FILLED);
        assertThat(buy.trades().getFirst().price()).isEqualByComparingTo("1500.05");
        assertThat(offTick.rejectReason()).isEqualTo(RejectReason.PRICE_NOT_ON_TICK); // tick size 0.05 from DB
        assertThat(matchingEngine.snapshot("INFY", 5).get().asks().getFirst().quantity()).isEqualTo(6);
    }
}
