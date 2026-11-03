package com.voicedeal.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import jakarta.servlet.http.Cookie;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Behaves like one browser: keeps the cookies the server sets (SESSION, XSRF-TOKEN) and echoes the CSRF
 * cookie as the X-XSRF-TOKEN header, so tests exercise the real session and CSRF flow.
 */
public class ApiClient {

	private final MockMvc mvc;
	private final Map<String, Cookie> cookies = new LinkedHashMap<>();
	private boolean sendCsrfHeader = true;
	private String remoteAddr;

	ApiClient(MockMvc mvc) {
		this.mvc = mvc;
	}

	public ApiClient withoutCsrfHeader() {
		sendCsrfHeader = false;
		return this;
	}

	/** Pretends every request comes from this client address (MockMvc otherwise uses 127.0.0.1). */
	public ApiClient fromAddress(String address) {
		remoteAddr = address;
		return this;
	}

	public ResultActions get(String path) throws Exception {
		return send(HttpMethod.GET, path, null);
	}

	public ResultActions post(String path, String json) throws Exception {
		return send(HttpMethod.POST, path, json);
	}

	public ResultActions patch(String path, String json) throws Exception {
		return send(HttpMethod.PATCH, path, json);
	}

	public ResultActions delete(String path, String json) throws Exception {
		return send(HttpMethod.DELETE, path, json);
	}

	/** Like a page load: makes sure the CSRF cookie exists before the first state-changing request. */
	public ApiClient primeCsrf() throws Exception {
		get("/api/health");
		return this;
	}

	public Cookie cookie(String name) {
		return cookies.get(name);
	}

	private ResultActions send(HttpMethod method, String path, String json) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, path);
		if (!cookies.isEmpty()) {
			builder.cookie(cookies.values().toArray(Cookie[]::new));
		}
		if (remoteAddr != null) {
			String address = remoteAddr;
			builder.with(request -> {
				request.setRemoteAddr(address);
				return request;
			});
		}
		Cookie csrf = cookies.get("XSRF-TOKEN");
		if (sendCsrfHeader && csrf != null) {
			builder.header("X-XSRF-TOKEN", csrf.getValue());
		}
		if (json != null) {
			builder.contentType(MediaType.APPLICATION_JSON).content(json);
		}
		ResultActions result = mvc.perform(builder);
		remember(result.andReturn().getResponse());
		return result;
	}

	private void remember(MockHttpServletResponse response) {
		for (Cookie cookie : response.getCookies()) {
			if (cookie.getMaxAge() == 0 || cookie.getValue() == null || cookie.getValue().isEmpty()) {
				cookies.remove(cookie.getName());
			} else {
				cookies.put(cookie.getName(), cookie);
			}
		}
	}
}
