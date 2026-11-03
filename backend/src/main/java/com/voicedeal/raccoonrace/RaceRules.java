package com.voicedeal.raccoonrace;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * 너구리 경주 규칙. 너구리 3마리 중 1등을 맞히면 건 칩의 2.9배(원금 포함)를 받는다(환수율 약 96.7%, 너구리 찾기와 같음).
 * 판을 열 때 1등을 고르게 뽑고, 화면이 그릴 너구리마다의 구간 통과 시각을 만든다. 1등은 6.5~7.5초에 도착하고
 * 나머지는 그보다 0.15~1.2초 늦게 도착한다(동착 없음). 구간마다 빠르기가 달라 중간에 앞서거니 뒤서거니 한다.
 */
public final class RaceRules {

	public static final int LANES = 3;
	public static final int SEGMENTS = 8;
	/** 배당(원금 포함) ×10. 100칩 단위라 나누어떨어진다. */
	static final long PAYOUT_TENTHS = 29;
	/** 마지막 너구리가 도착한 뒤 결과를 내기까지 기다리는 시간. */
	static final int AFTER_FINISH_MS = 600;

	/** winner는 1~3, splits[i]는 (i+1)번 너구리의 구간 통과 시각(출발 뒤 ms, 늘어나는 순서, 마지막이 도착). */
	public record Race(int winner, List<List<Integer>> splits) {

		public int finishMs(int lane) {
			List<Integer> s = splits.get(lane - 1);
			return s.get(s.size() - 1);
		}

		/** 마지막 너구리가 도착하고 잠시 뒤, 결과를 내는 시각(출발 뒤 ms). */
		public int durationMs() {
			int last = 0;
			for (int lane = 1; lane <= LANES; lane++) {
				last = Math.max(last, finishMs(lane));
			}
			return last + AFTER_FINISH_MS;
		}
	}

	private RaceRules() {
	}

	static Race draw(RandomGenerator random) {
		int winner = 1 + random.nextInt(LANES);
		int winnerFinish = 6500 + random.nextInt(1001);
		List<List<Integer>> splits = new ArrayList<>();
		List<Integer> used = new ArrayList<>();
		for (int lane = 1; lane <= LANES; lane++) {
			int finish;
			if (lane == winner) {
				finish = winnerFinish;
			}
			else {
				do {
					finish = winnerFinish + 150 + random.nextInt(1051);
				} while (used.contains(finish));
			}
			used.add(finish);
			splits.add(splits(finish, random));
		}
		return new Race(winner, splits);
	}

	/** 구간마다 빠르기 0.7~1.3배로 나눈 누적 통과 시각. 마지막은 정확히 finish. */
	static List<Integer> splits(int finish, RandomGenerator random) {
		double[] weights = new double[SEGMENTS];
		double total = 0;
		for (int i = 0; i < SEGMENTS; i++) {
			weights[i] = 0.7 + random.nextDouble() * 0.6;
			total += weights[i];
		}
		List<Integer> times = new ArrayList<>();
		double sum = 0;
		int previous = 0;
		for (int i = 0; i < SEGMENTS - 1; i++) {
			sum += weights[i];
			int t = Math.max(previous + 1, (int) Math.round(finish * sum / total));
			times.add(t);
			previous = t;
		}
		times.add(finish);
		return times;
	}

	static long payout(long stake) {
		return stake * PAYOUT_TENTHS / 10;
	}

	static String target(int lane) {
		return "RR_" + lane;
	}

	static int lane(String target) {
		return Integer.parseInt(target.substring(3));
	}

	static String rulesSnapshot() {
		return "{\"game\":\"RACCOON_RACE\",\"lanes\":3,\"payout\":2.9}";
	}

	static String splitsJson(Race race) {
		StringBuilder json = new StringBuilder("[");
		for (int i = 0; i < race.splits().size(); i++) {
			json.append(i == 0 ? "" : ",").append(race.splits().get(i).toString().replace(" ", ""));
		}
		return json.append(']').toString();
	}
}
