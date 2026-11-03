package com.voicedeal.user;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SignupAddressTest {

	@Test
	void ipv4IsKeptAsIs() {
		assertThat(SignupAddress.key(" 203.0.113.7 ")).isEqualTo("203.0.113.7");
	}

	@Test
	void ipv6IsGroupedBySlash64() {
		assertThat(SignupAddress.key("2001:db8:1:2:aaaa:bbbb:cccc:dddd")).isEqualTo("2001:db8:1:2:0:0:0:0/64");
		assertThat(SignupAddress.key("2001:db8:1:2::1")).isEqualTo(SignupAddress.key("2001:db8:1:2:ffff::9"));
	}

	@Test
	void loopbackUnknownAndHostNamesAreNotLimited() {
		assertThat(SignupAddress.key("127.0.0.1")).isNull();
		assertThat(SignupAddress.key("::1")).isNull();
		assertThat(SignupAddress.key(null)).isNull();
		assertThat(SignupAddress.key("")).isNull();
		assertThat(SignupAddress.key("example.com")).isNull();
	}
}
