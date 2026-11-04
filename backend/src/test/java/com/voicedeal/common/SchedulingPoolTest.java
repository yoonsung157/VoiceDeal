package com.voicedeal.common;

import static org.assertj.core.api.Assertions.*;

import java.io.InputStream;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 예약 작업이 스레드 하나에 줄 서지 않게 한 설정(application.properties의 spring.task.scheduling.pool.size).
 * 통합 테스트는 예약 작업을 꺼 스케줄러가 없으므로, 운영 설정 값으로 Spring Boot 스케줄러만 띄워 본다.
 */
class SchedulingPoolTest {

	@Configuration
	@EnableScheduling
	static class Scheduling {
	}

	@Test
	void longCleanupDoesNotBlockGameTicks() throws Exception {
		String size = appProperty("spring.task.scheduling.pool.size");
		new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
			.withUserConfiguration(Scheduling.class)
			.withPropertyValues("spring.task.scheduling.pool.size=" + size)
			.run(context -> {
				ThreadPoolTaskScheduler scheduler = context.getBean(ThreadPoolTaskScheduler.class);
				// getPoolSize()는 지금 만들어진 스레드 수라 처음엔 0이다. 설정된 크기를 본다.
				assertThat(scheduler.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(3);
				// 오래 걸리는 작업(한 시간마다 도는 기록 정리처럼)이 도는 동안에도 다른 작업(판 진행)이 바로 돈다.
				CountDownLatch release = new CountDownLatch(1);
				CountDownLatch tick = new CountDownLatch(1);
				scheduler.execute(() -> {
					try {
						release.await(5, TimeUnit.SECONDS);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				});
				scheduler.execute(tick::countDown);
				try {
					assertThat(tick.await(2, TimeUnit.SECONDS)).isTrue();
				} finally {
					release.countDown();
				}
			});
	}

	private static String appProperty(String key) throws Exception {
		Properties properties = new Properties();
		try (InputStream in = SchedulingPoolTest.class.getResourceAsStream("/application.properties")) {
			properties.load(in);
		}
		return properties.getProperty(key);
	}
}
