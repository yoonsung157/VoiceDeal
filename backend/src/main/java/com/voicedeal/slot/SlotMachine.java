package com.voicedeal.slot;

import java.util.ArrayList;
import java.util.List;

/**
 * 3릴 × 3행, 5줄 슬롯의 순수 규칙. 멈춘 위치(릴마다 띠의 칸 번호)를 받아 화면과 당첨 줄, 지급액을 계산한다.
 * 멈춘 칸이 가운데 행이고 그 앞·뒤 칸이 위·아래 행에 보인다.
 */
public final class SlotMachine {

	public static final int REELS = 3;
	public static final int ROWS = 3;
	public static final long MIN_STAKE = 100;
	public static final long STAKE_UNIT = 100;

	/** 세 릴이 함께 쓰는 32칸 띠. 그림 수와 배치는 환수율 96.44%에 맞춘 값이라 바꾸면 테스트를 다시 맞춰야 한다. */
	public static final List<SlotSymbol> REEL = parse("CMCLCBMC7CLMCCMLCBWCMCLCM7CBCLMC");

	/** 지급이 없으면 LOSE, 스핀 금액만 돌려받으면(체리 한 줄) PUSH, 그보다 많으면 WIN. */
	public enum Outcome {
		WIN, PUSH, LOSE
	}

	public record LineWin(PayLine line, SlotSymbol symbol, int multiplier, long payout) {
	}

	/** reels는 릴별 위→아래 3칸이다. totalMultiplier는 당첨 줄 배당의 합(한 줄 금액 기준)이다. */
	public record Spin(List<Integer> stops, List<List<SlotSymbol>> reels, List<LineWin> lineWins, int totalMultiplier,
			long payout, Outcome outcome) {
	}

	private SlotMachine() {
	}

	public static void validateStake(long stake) {
		// 최대 금액은 없다(2026-11-03 사용자 결정 "싹다 배팅제한 없애고", 잔액까지). 잔액 검사는 베팅을 받는 서비스가 한다.
		if (stake < MIN_STAKE || stake % STAKE_UNIT != 0) {
			throw new IllegalArgumentException(
					"stake must be at least " + MIN_STAKE + " in units of " + STAKE_UNIT + ": " + stake);
		}
	}

	public static Spin spin(int[] stops, long stake) {
		validateStake(stake);
		if (stops.length != REELS) {
			throw new IllegalArgumentException("stops must have " + REELS + " entries");
		}
		List<List<SlotSymbol>> reels = new ArrayList<>();
		List<Integer> stopList = new ArrayList<>();
		for (int stop : stops) {
			if (stop < 0 || stop >= REEL.size()) {
				throw new IllegalArgumentException("stop out of range: " + stop);
			}
			stopList.add(stop);
			reels.add(List.of(at(stop - 1), at(stop), at(stop + 1)));
		}

		long lineStake = stake / PayLine.values().length;
		List<LineWin> wins = new ArrayList<>();
		int total = 0;
		for (PayLine line : PayLine.values()) {
			SlotSymbol symbol = lineSymbol(reels, line);
			if (symbol != null) {
				wins.add(new LineWin(line, symbol, symbol.linePay(), lineStake * symbol.linePay()));
				total += symbol.linePay();
			}
		}
		long payout = lineStake * total;
		Outcome outcome = payout == 0 ? Outcome.LOSE : payout == stake ? Outcome.PUSH : Outcome.WIN;
		return new Spin(List.copyOf(stopList), List.copyOf(reels), List.copyOf(wins), total, payout, outcome);
	}

	/** 줄의 세 칸이 같은 그림(너구리는 무엇이든 대신)이면 그 그림, 아니면 null. 세 칸 모두 너구리면 너구리다. */
	static SlotSymbol lineSymbol(List<List<SlotSymbol>> reels, PayLine line) {
		SlotSymbol match = null;
		for (int reel = 0; reel < REELS; reel++) {
			SlotSymbol symbol = reels.get(reel).get(line.row(reel));
			if (symbol == SlotSymbol.WILD) {
				continue;
			}
			if (match == null) {
				match = symbol;
			} else if (match != symbol) {
				return null;
			}
		}
		return match == null ? SlotSymbol.WILD : match;
	}

	private static SlotSymbol at(int index) {
		return REEL.get(Math.floorMod(index, REEL.size()));
	}

	private static List<SlotSymbol> parse(String strip) {
		List<SlotSymbol> symbols = new ArrayList<>();
		for (char c : strip.toCharArray()) {
			symbols.add(switch (c) {
				case 'C' -> SlotSymbol.CHERRY;
				case 'M' -> SlotSymbol.LEMON;
				case 'L' -> SlotSymbol.BELL;
				case 'B' -> SlotSymbol.BAR;
				case '7' -> SlotSymbol.SEVEN;
				case 'W' -> SlotSymbol.WILD;
				default -> throw new IllegalArgumentException("unknown symbol: " + c);
			});
		}
		return List.copyOf(symbols);
	}
}
