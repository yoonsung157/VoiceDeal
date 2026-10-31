package com.voicedeal.baccarat;

/** payoutAmount는 원금을 포함한 총 지급액이다. 미적중이면 0. */
public record Settlement(BetOutcome outcome, long payoutAmount) {
}
