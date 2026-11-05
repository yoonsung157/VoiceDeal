package com.voicedeal.common;

import java.util.function.IntSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 한 시간마다 쌓이는 기록을 정리한다(서버를 켜고 2분 뒤 처음). 통합 테스트는 공유 테이블 스케줄러처럼 끈다. */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.live-tables.scheduler", havingValue = "true", matchIfMissing = true)
public class RecordCleanup {

	private static final Logger log = LoggerFactory.getLogger(RecordCleanup.class);
	// 한 번 돌 때 묶음을 이만큼까지만 처리한다. 처음에 밀린 것은 몇 시간에 걸쳐 따라잡는다.
	static final int MAX_BATCHES = 50;

	private final RecordCleanupService cleanup;
	private final CleanupHistory history;

	public RecordCleanup(RecordCleanupService cleanup, CleanupHistory history) {
		this.cleanup = cleanup;
		this.history = history;
	}

	@Scheduled(initialDelay = 120_000, fixedDelay = 3_600_000)
	public void run() {
		report("처리하고 30일 지난 오류 신고 사진", cleanup.purgeResolvedReportImages());
		report("7일 지난 요청 응답", drain(cleanup::expireRequestReplies));
		report("베팅 없이 하루 지난 공유 판", drain(cleanup::purgeEmptySharedRounds));
		report("하루 지난 게임 초대", drain(cleanup::purgeOldInvites));
	}

	/** 묶음이 꽉 차 있는 동안 이어서 처리한다(최대 MAX_BATCHES번). */
	static int drain(IntSupplier batch) {
		int total = 0;
		for (int i = 0; i < MAX_BATCHES; i++) {
			int done = batch.getAsInt();
			total += done;
			if (done < RecordCleanupService.BATCH) {
				break;
			}
		}
		return total;
	}

	private void report(String what, int count) {
		history.record(what, count);
		if (count > 0) {
			log.info("{} {}개를 정리했습니다.", what, count);
		}
	}
}
