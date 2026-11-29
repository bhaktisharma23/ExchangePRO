package com.exchangepro.marketmaker;

import com.exchangepro.account.AccountService;
import com.exchangepro.audit.AuditService;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.marketdata.LiveMarketState;
import com.exchangepro.matching.MatchingEngineService;
import com.exchangepro.portfolio.PositionService;
import com.exchangepro.trading.TradingService;
import com.exchangepro.user.UserService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Creates the simulated market maker when {@code exchangepro.market-maker.enabled=true} and refreshes its quotes
 * on its own thread ("market-maker") once the application is ready.
 */
@Configuration
@ConditionalOnProperty(prefix = "exchangepro.market-maker", name = "enabled", havingValue = "true")
class MarketMakerConfig {

    private static final Logger log = LoggerFactory.getLogger(MarketMakerConfig.class);

    @Bean
    MarketMakerService marketMakerService(MarketMakerProperties properties, AccountService accounts,
                                          UserService users, PositionService positions, InstrumentService instruments,
                                          MatchingEngineService engine, TradingService trading,
                                          LiveMarketState market, AuditService audit,
                                          PlatformTransactionManager transactionManager) {
        return new MarketMakerService(properties, accounts, users, positions, instruments, engine, trading, market,
                audit, transactionManager);
    }

    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService marketMakerScheduler() {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "market-maker");
            t.setDaemon(true);
            return t;
        });
    }

    @Bean
    ApplicationListener<ApplicationReadyEvent> marketMakerStarter(MarketMakerService marketMaker,
                                                                 MarketMakerProperties properties,
                                                                 ScheduledExecutorService marketMakerScheduler) {
        return event -> {
            marketMaker.bootstrap();
            marketMakerScheduler.scheduleWithFixedDelay(() -> {
                try {
                    marketMaker.refreshAll();
                } catch (RuntimeException ex) {
                    // Never let an exception escape: it would silently cancel the scheduled task.
                    log.error("Market maker refresh failed", ex);
                }
            }, properties.initialDelay().toMillis(), properties.refreshInterval().toMillis(), TimeUnit.MILLISECONDS);
            log.info("SIMULATED market maker quoting every {} ({} level(s) per side)",
                    properties.refreshInterval(), properties.levels());
        };
    }
}
