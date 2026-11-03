package com.voicedeal.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdminBackupStatusTest {

	@TempDir
	Path dir;

	private static final Clock NOW = Clock.fixed(Instant.parse("2026-11-04T01:00:00Z"), ZoneOffset.UTC);

	private AdminBackupStatus.Status read(String content) throws IOException {
		Path file = dir.resolve("backup-status");
		Files.writeString(file, content);
		return new AdminBackupStatus(file, NOW).read();
	}

	@Test
	void recentSuccessIsOk() throws IOException {
		var status = read("attempt=2026-11-03T18:00:05Z\nresult=OK\nfile=voicedeal-x.dump.enc\nlast_success=2026-11-03T18:00:05Z\n");
		assertThat(status.state()).isEqualTo(AdminBackupStatus.State.OK);
		assertThat(status.lastSuccessAt()).isEqualTo("2026-11-03T18:00:05Z");
		assertThat(status.file()).isEqualTo("voicedeal-x.dump.enc");
	}

	@Test
	void failureKeepsLastSuccessAndShowsFailed() throws IOException {
		var status = read("attempt=2026-11-03T18:00:05Z\nresult=FAILED\nfile=voicedeal-y.dump.enc\nlast_success=2026-11-03T02:00:00Z\n");
		assertThat(status.state()).isEqualTo(AdminBackupStatus.State.FAILED);
		assertThat(status.lastSuccessAt()).isEqualTo("2026-11-03T02:00:00Z");
	}

	@Test
	void noSuccessForMoreThanADayIsStaleEvenIfLastResultWasOk() throws IOException {
		assertThat(read("attempt=2026-11-02T18:00:00Z\nresult=OK\nlast_success=2026-11-02T18:00:00Z\n").state())
				.isEqualTo(AdminBackupStatus.State.STALE);
		assertThat(read("attempt=2026-11-03T18:00:00Z\nresult=FAILED\nlast_success=\n").state())
				.isEqualTo(AdminBackupStatus.State.STALE);
	}

	@Test
	void skippedWhenDriveIsNotConnectedAndNoneWithoutFile() throws IOException {
		assertThat(read("attempt=2026-11-03T18:00:00Z\nresult=SKIPPED\nfile=\nlast_success=\n").state())
				.isEqualTo(AdminBackupStatus.State.SKIPPED);
		assertThat(new AdminBackupStatus(dir.resolve("missing"), NOW).read().state()).isEqualTo(AdminBackupStatus.State.NONE);
	}
}
