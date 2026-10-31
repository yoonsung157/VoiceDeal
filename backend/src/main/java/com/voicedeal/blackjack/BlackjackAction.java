package com.voicedeal.blackjack;

public enum BlackjackAction {
	/** 딜러 업카드가 A일 때 피크 전에 묻는다. */
	INSURE, DECLINE_INSURANCE,
	HIT, STAND, DOUBLE, SPLIT
}
