package com.voicedeal.holdem;

/**
 * 노리밋 베팅 행동. 아무도 걸지 않았으면 체크·레이즈(첫 베팅)·올인·폴드, 누군가 걸었으면 콜·레이즈·올인·폴드다.
 * 레이즈는 이번 베팅 라운드에 놓을 총액(raise to)을 함께 보낸다.
 */
public enum HoldemAction {
	FOLD, CHECK, CALL, RAISE, ALL_IN
}
