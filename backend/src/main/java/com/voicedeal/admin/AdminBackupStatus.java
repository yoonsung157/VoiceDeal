package com.voicedeal.admin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 서버 밖(Google Drive) 백업의 마지막 결과. infra/lightsail/backup.sh가 매일 남기는 상태 파일(key=value 줄)을 읽는다.
 * 하루(26시간) 넘게 성공이 없으면 STALE로 본다. 백업은 매일 03:00에 돌므로 몇 시간 늦어도 경고하지 않게 여유를 둔다.
 */
@Component
@Profile("!skeleton")
public class AdminBackupStatus {

	static final Duration STALE_AFTER = Duration.ofHours(26);

	/** OK·FAILED·SKIPPED는 backup.sh가 쓴 마지막 결과, STALE은 성공이 오래됨, NONE은 상태 파일이 없음(로컬 개발 등). */
	public enum State {
		OK, FAILED, SKIPPED, STALE, NONE
	}

	public record Status(State state, String lastAttemptAt, String lastSuccessAt, String file) {
	}

	private final Path file;
	private final Clock clock;

	@Autowired
	public AdminBackupStatus(@Value("${app.backup-status-file:/var/lib/voicedeal/backup-status}") String file) {
		this(Path.of(file), Clock.systemUTC());
	}

	AdminBackupStatus(Path file, Clock clock) {
		this.file = file;
		this.clock = clock;
	}

	public Status read() {
		Map<String, String> values = new HashMap<>();
		try {
			for (String line : Files.readAllLines(file)) {
				int eq = line.indexOf('=');
				if (eq > 0) values.put(line.substring(0, eq).strip(), line.substring(eq + 1).strip());
			}
		} catch (IOException e) {
			return new Status(State.NONE, null, null, null);
		}
		String attempt = blankToNull(values.get("attempt"));
		String success = blankToNull(values.get("last_success"));
		State state = parseState(values.get("result"));
		// 마지막 결과가 무엇이든, 연결이 설정된 뒤로 하루 넘게 성공이 없으면 경고한다(백업 자체가 멈춘 경우 포함).
		if (state != State.SKIPPED && isOld(success)) state = State.STALE;
		return new Status(state, attempt, success, blankToNull(values.get("file")));
	}

	private boolean isOld(String success) {
		if (success == null) return true;
		try {
			return Duration.between(Instant.parse(success), clock.instant()).compareTo(STALE_AFTER) > 0;
		} catch (DateTimeParseException e) {
			return true;
		}
	}

	private static State parseState(String result) {
		if (result == null) return State.FAILED;
		return switch (result.strip()) {
			case "OK" -> State.OK;
			case "SKIPPED" -> State.SKIPPED;
			default -> State.FAILED;
		};
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value;
	}
}
