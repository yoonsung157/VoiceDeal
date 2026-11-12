package com.voicedeal.common;

import java.io.IOException;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authorization.AuthorizationDecision;
import com.voicedeal.admin.AdminAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
public class SecurityConfig {

	static final Duration SESSION_LIFETIME = Duration.ofDays(7);
	static final String SESSION_COOKIE = "SESSION";

	@Bean
	public CookieCsrfTokenRepository csrfTokenRepository(@Value("${app.cookie-secure:true}") boolean secure) {
		// 프론트가 XSRF-TOKEN 쿠키를 읽어 X-XSRF-TOKEN 헤더로 돌려보낸다.
		CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
		repository.setCookieCustomizer(cookie -> cookie.secure(secure).sameSite("Lax"));
		return repository;
	}

	/**
	 * 세션 쿠키를 코드로 고정한다. 지정하지 않으면 Spring Session이 서블릿 컨테이너의 쿠키 설정을 따라가
	 * 환경에 따라 HttpOnly·Secure가 빠질 수 있다(MockMvc 테스트에서 확인).
	 */
	@Bean
	public CookieSerializer cookieSerializer(@Value("${app.cookie-secure:true}") boolean secure) {
		DefaultCookieSerializer serializer = new DefaultCookieSerializer();
		serializer.setCookieName(SESSION_COOKIE);
		serializer.setCookiePath("/");
		serializer.setUseHttpOnlyCookie(true);
		serializer.setUseSecureCookie(secure);
		serializer.setSameSite("Lax");
		// 브라우저를 닫아도 로그인 후 최대 7일 유지한다. 서버 세션도 7일 미사용 시 만료된다.
		serializer.setCookieMaxAge((int) SESSION_LIFETIME.toSeconds());
		return serializer;
	}

	@Bean
	public SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	@Bean
	public PasswordEncoder passwordEncoder() {
		// {bcrypt} 접두어를 붙여 저장하므로 나중에 해시 방식을 바꿔도 기존 비밀번호를 검증할 수 있다.
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http, CookieCsrfTokenRepository csrfTokenRepository,
			SecurityContextRepository securityContextRepository, Environment environment, ObjectProvider<AdminAccess> admins) throws Exception {
		boolean dev = environment.matchesProfiles("dev");
		CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();
		// 토큰을 매 요청 읽어 쿠키가 항상 준비되게 한다. 앱 시작 시 GET 한 번이면 POST를 보낼 수 있다.
		csrfHandler.setCsrfRequestAttributeName(null);
		http
			.authorizeHttpRequests(auth -> {
				// 배포 스크립트가 서버 안에서 /actuator/health를 확인한다(Caddy는 /api만 외부에 연다).
				// 로비 랭킹(닉네임·잔액 상위 3명)과 화면 위 공지 띠는 로그인 전에도 보인다.
				auth.requestMatchers("/api/health", "/actuator/health", "/actuator/health/**", "/error").permitAll()
					.requestMatchers(HttpMethod.GET, "/api/ranking", "/api/notice").permitAll()
					.requestMatchers(HttpMethod.POST, "/api/auth/signup", "/api/auth/login").permitAll();
				if (dev) {
					auth.requestMatchers(HttpMethod.POST, "/api/dev/users").permitAll();
				}
				auth.requestMatchers("/api/admin/**").access((authentication, context) -> {
					AdminAccess access = admins.getIfAvailable();
					return new AuthorizationDecision(access != null && access.allowed(authentication.get()));
				});
				auth.anyRequest().authenticated();
			})
			.csrf(csrf -> {
				csrf.csrfTokenRepository(csrfTokenRepository).csrfTokenRequestHandler(csrfHandler);
				if (dev) {
					// 개발용 헤더 요청은 쿠키로 인증하지 않아 CSRF 대상이 아니다. 세션 쿠키가 있으면 평소처럼 검사한다.
					csrf.ignoringRequestMatchers(withoutSessionCookie());
				}
			})
			.securityContext(context -> context.securityContextRepository(securityContextRepository))
			.exceptionHandling(errors -> errors
				.authenticationEntryPoint((request, response, exception) -> writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
					"UNAUTHENTICATED", "로그인이 필요합니다."))
				.accessDeniedHandler((request, response, exception) -> writeError(response, HttpServletResponse.SC_FORBIDDEN,
					"FORBIDDEN", "요청이 거부되었습니다. 페이지를 새로고침해 주세요.")))
			.requestCache(AbstractHttpConfigurer::disable)
			.formLogin(AbstractHttpConfigurer::disable)
			.httpBasic(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable);
		if (dev) {
			http.addFilterBefore(new DevHeaderAuthenticationFilter(), CsrfFilter.class);
		}
		return http.build();
	}

	private static RequestMatcher withoutSessionCookie() {
		return request -> {
			Cookie[] cookies = request.getCookies();
			if (cookies == null) {
				return true;
			}
			for (Cookie cookie : cookies) {
				if (SESSION_COOKIE.equals(cookie.getName())) {
					return false;
				}
			}
			return true;
		};
	}

	// 보안 필터는 MVC 밖이라 ApiExceptionHandler를 거치지 않는다. code·message는 따옴표 없는 고정 문자열이다.
	private static void writeError(HttpServletResponse response, int status, String code, String message) throws IOException {
		response.setStatus(status);
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
	}
}
