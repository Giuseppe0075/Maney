package com.giuseppesica.maney.marketdata.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronTrigger;

/**
 * Scheduling exists only for {@link ScheduledRefreshJob}, and only with market data on, so tests
 * ({@code maney.market-data.enabled=false}) have no scheduler at all. The cron comes from {@code ManeyProperties};
 * {@code -} registers nothing.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "maney.market-data.enabled", matchIfMissing = true)
@EnableScheduling
public class ScheduledRefreshConfig implements SchedulingConfigurer {

    private final ScheduledRefreshJob job;

    public ScheduledRefreshConfig(ScheduledRefreshJob job) {
        this.job = job;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        if (job.cronExpression() != null) {
            registrar.addTriggerTask(job::runScheduled, new CronTrigger(job.cronExpression(), job.zone()));
        }
    }
}
