package com.voicedeal.videopoker;

import java.util.Arrays;
import java.util.List;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;

/** 비디오 포커(Jacks or Better, 8/5) 규칙: 판돈 조건과 5장 족보 판정. 외부 상태가 없는 순수 함수다. */
public final class VideoPokerRules {

	public static final int HAND_SIZE = 5;
	public static final long MIN_STAKE = 100;
	public static final long STAKE_UNIT = 100;

	private VideoPokerRules() {
	}

	public static void validateStake(long stake) {
		// 최대 금액은 없다(2026-11-03 사용자 결정 "싹다 배팅제한 없애고", 잔액까지). 잔액 검사는 베팅을 받는 서비스가 한다.
		if (stake < MIN_STAKE || stake % STAKE_UNIT != 0) {
			throw new IllegalArgumentException("stake: " + stake);
		}
	}

	/** 판돈과 족보로 돌려받을 칩(원금 포함). */
	public static long payout(VideoPokerHand hand, long stake) {
		return stake * hand.multiplier();
	}

	/** 2=2 … 10=10, J=11, Q=12, K=13, A=14. 스트레이트에서는 A를 1로도 본다. */
	static int strength(Rank rank) {
		return rank == Rank.ACE ? 14 : rank.ordinal() + 1;
	}

	public static VideoPokerHand evaluate(List<Card> cards) {
		if (cards.size() != HAND_SIZE) {
			throw new IllegalArgumentException("cards: " + cards.size());
		}
		int[] counts = new int[15];
		for (Card card : cards) {
			counts[strength(card.rank())]++;
		}
		boolean flush = cards.stream().map(Card::suit).distinct().count() == 1;
		int[] ranks = cards.stream().mapToInt(card -> strength(card.rank())).sorted().toArray();
		boolean distinct = Arrays.stream(ranks).distinct().count() == HAND_SIZE;
		boolean wheel = Arrays.equals(ranks, new int[] { 2, 3, 4, 5, 14 });
		boolean straight = distinct && (ranks[4] - ranks[0] == 4 || wheel);

		if (straight && flush) {
			return ranks[0] == 10 ? VideoPokerHand.ROYAL_FLUSH : VideoPokerHand.STRAIGHT_FLUSH;
		}
		int pairs = 0;
		boolean three = false;
		boolean highPair = false;
		for (int strength = 2; strength <= 14; strength++) {
			switch (counts[strength]) {
				case 4 -> {
					return VideoPokerHand.FOUR_OF_A_KIND;
				}
				case 3 -> three = true;
				case 2 -> {
					pairs++;
					highPair |= strength >= 11;
				}
				default -> {
				}
			}
		}
		if (three && pairs == 1) {
			return VideoPokerHand.FULL_HOUSE;
		}
		if (flush) {
			return VideoPokerHand.FLUSH;
		}
		if (straight) {
			return VideoPokerHand.STRAIGHT;
		}
		if (three) {
			return VideoPokerHand.THREE_OF_A_KIND;
		}
		if (pairs == 2) {
			return VideoPokerHand.TWO_PAIR;
		}
		return highPair ? VideoPokerHand.JACKS_OR_BETTER : VideoPokerHand.NOTHING;
	}
}
