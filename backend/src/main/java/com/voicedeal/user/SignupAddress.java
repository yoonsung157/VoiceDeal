package com.voicedeal.user;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

/** 가입 제한에 쓰는 주소 키. IPv6는 한 집·한 기기가 쉽게 바꿀 수 있는 아래 64비트를 지운 /64 대역으로 묶는다. */
final class SignupAddress {

	private SignupAddress() {
	}

	/**
	 * 요청 주소(운영은 Caddy가 넘긴 X-Forwarded-For를 Tomcat이 풀어 준 실제 접속 주소)를 키로 바꾼다.
	 * 루프백(서버 안·로컬 개발·테스트)과 알 수 없는 주소는 제한하지 않도록 null.
	 */
	static String key(String remoteAddr) {
		if (remoteAddr == null || remoteAddr.isBlank() || !isLiteral(remoteAddr.strip())) {
			return null;
		}
		try {
			InetAddress address = InetAddress.getByName(remoteAddr.strip());
			if (address.isLoopbackAddress() || address.isAnyLocalAddress()) {
				return null;
			}
			if (address instanceof Inet6Address) {
				byte[] bytes = address.getAddress();
				for (int i = 8; i < 16; i++) {
					bytes[i] = 0;
				}
				return InetAddress.getByAddress(bytes).getHostAddress() + "/64";
			}
			return address.getHostAddress();
		} catch (UnknownHostException e) {
			return null;
		}
	}

	// 이름이면 getByName이 DNS를 찾으므로 숫자·점·콜론(·IPv6 범위 %)으로 된 주소만 받는다.
	private static boolean isLiteral(String value) {
		return value.chars().allMatch(c -> Character.digit(c, 16) >= 0 || c == '.' || c == ':' || c == '%');
	}
}
