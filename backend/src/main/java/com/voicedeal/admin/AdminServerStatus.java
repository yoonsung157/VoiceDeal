package com.voicedeal.admin;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 운영 서버 상태(디스크·메모리·JVM 힙·최근 오류 수). 관리자가 SSH 없이 서버 문제를 일찍 알아채도록 대시보드에 함께 보낸다.
 * 메모리는 `free`의 available과 같은 값(/proc/meminfo의 MemAvailable)을 쓰고, 없으면(Windows 등) JVM이 아는 여유 메모리로 대신한다.
 * 힙 경고는 순간 사용량이 아니라 마지막 GC 직후 남은 양으로 본다(SerialGC는 수거 전까지 사용량이 높게 쌓이므로).
 */
@Component
@Profile("!skeleton")
public class AdminServerStatus {

	public record Gauge(long totalBytes, long freeBytes, boolean warn) {
	}

	public record Heap(long maxBytes, long usedBytes, long usedAfterGcBytes, boolean warn) {
	}

	public record Errors(int last24h, String countingSince, boolean warn) {
	}

	public record Status(Gauge disk, Gauge memory, Heap heap, Errors errors) {
	}

	/** 기준값. 운영에서 바꾸거나 화면의 경고를 시험할 때 app.server-status.* 속성으로 덮어쓴다. */
	public record Limits(double diskFreePercent, double memoryFreePercent, double heapUsedPercent, int errors24h) {
	}

	private final Path disk;
	private final Path meminfo;
	private final Limits limits;
	private final ErrorLogCounter errors;

	@Autowired
	public AdminServerStatus(@Value("${app.server-status.disk-path:/}") String disk,
			@Value("${app.server-status.disk-free-percent:15}") double diskFreePercent,
			@Value("${app.server-status.memory-free-percent:10}") double memoryFreePercent,
			@Value("${app.server-status.heap-used-percent:90}") double heapUsedPercent,
			@Value("${app.server-status.errors-24h:5}") int errors24h, ErrorLogCounter errors) {
		this(Path.of(disk), Path.of("/proc/meminfo"), new Limits(diskFreePercent, memoryFreePercent, heapUsedPercent, errors24h), errors);
	}

	AdminServerStatus(Path disk, Path meminfo, Limits limits, ErrorLogCounter errors) {
		this.disk = disk;
		this.meminfo = meminfo;
		this.limits = limits;
		this.errors = errors;
	}

	public Status read() {
		int errorCount = errors.last24h();
		return new Status(disk(), memory(), heap(), new Errors(errorCount, errors.countingSince().toString(), errorCount >= limits.errors24h()));
	}

	private Gauge disk() {
		try {
			var store = Files.getFileStore(disk);
			return gauge(store.getTotalSpace(), store.getUsableSpace(), limits.diskFreePercent());
		} catch (IOException e) {
			return null;
		}
	}

	private Gauge memory() {
		Map<String, Long> values = new HashMap<>();
		try {
			for (String line : Files.readAllLines(meminfo)) {
				String[] parts = line.split("\\s+");
				if (parts.length >= 2 && parts[0].endsWith(":")) values.put(parts[0].substring(0, parts[0].length() - 1), Long.parseLong(parts[1]) * 1024);
			}
		} catch (IOException | NumberFormatException e) {
			values.clear();
		}
		if (values.containsKey("MemTotal") && values.containsKey("MemAvailable"))
			return gauge(values.get("MemTotal"), values.get("MemAvailable"), limits.memoryFreePercent());
		if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)
			return gauge(os.getTotalMemorySize(), os.getFreeMemorySize(), limits.memoryFreePercent());
		return null;
	}

	private Heap heap() {
		MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
		long max = heap.getMax() > 0 ? heap.getMax() : heap.getCommitted();
		long afterGc = 0;
		for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
			MemoryUsage usage = pool.getType() == MemoryType.HEAP ? pool.getCollectionUsage() : null;
			if (usage != null) afterGc += usage.getUsed();
		}
		return new Heap(max, heap.getUsed(), afterGc, max > 0 && afterGc * 100.0 / max > limits.heapUsedPercent());
	}

	private static Gauge gauge(long total, long free, double minFreePercent) {
		return new Gauge(total, free, total > 0 && free * 100.0 / total < minFreePercent);
	}
}
