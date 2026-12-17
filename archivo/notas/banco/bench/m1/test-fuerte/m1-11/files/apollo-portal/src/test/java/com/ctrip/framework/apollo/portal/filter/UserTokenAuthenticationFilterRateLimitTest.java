/*
 * Copyright 2025 Apollo Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */
package com.ctrip.framework.apollo.portal.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ctrip.framework.apollo.portal.entity.po.UserToken;
import com.ctrip.framework.apollo.portal.service.UserTokenService;
import com.ctrip.framework.apollo.portal.util.UserTokenAuditUtil;
import com.ctrip.framework.apollo.portal.util.UserTokenAuthUtil;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Verifies the response written by {@link UserTokenAuthenticationFilter} when a user token exceeds
 * its rate limit: the filter must answer directly with a JSON body instead of delegating to
 * {@code HttpServletResponse#sendError}, and must not continue the filter chain.
 */
@ExtendWith(MockitoExtension.class)
class UserTokenAuthenticationFilterRateLimitTest {

  private static final int TOO_MANY_REQUESTS = 429;
  private static final String EXPECTED_BODY =
      "{\"message\":\"Too Many Requests, the flow is limited\"}";

  @Mock
  private UserTokenService userTokenService;

  @Mock
  private UserTokenAuthUtil userTokenAuthUtil;

  @Mock
  private UserTokenAuditUtil userTokenAuditUtil;

  @Mock
  private FilterChain filterChain;

  private UserTokenAuthenticationFilter filter;

  @BeforeEach
  void setUp() {
    filter =
        new UserTokenAuthenticationFilter(userTokenService, userTokenAuthUtil, userTokenAuditUtil);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void exceedingRateLimitRespondsWithJsonTooManyRequestsWithoutSendError() throws Exception {
    // The rate limiter cache is static and keyed by token prefix, so use a prefix unique to
    // this test to keep it isolated from any other test in the same JVM.
    String tokenPrefix = "ratelimit-json-body";
    String token = UserTokenService.TOKEN_PREFIX + tokenPrefix + "_secret";
    UserToken userToken = newUserToken(tokenPrefix, 1);

    MockHttpServletRequest firstRequest = newRequest(token);
    MockHttpServletResponse firstResponse = new MockHttpServletResponse();
    when(userTokenService.authenticate(token, firstRequest)).thenReturn(userToken);

    // The first request consumes the single permit and goes through the chain.
    filter.doFilter(firstRequest, firstResponse, filterChain);
    verify(filterChain).doFilter(firstRequest, firstResponse);
    SecurityContextHolder.clearContext();

    MockHttpServletRequest limitedRequest = newRequest(token);
    MockHttpServletResponse limitedResponse = new MockHttpServletResponse();
    when(userTokenService.authenticate(token, limitedRequest)).thenReturn(userToken);

    // The second one, right after, exceeds the limit of 1 request per second.
    filter.doFilter(limitedRequest, limitedResponse, filterChain);

    assertEquals(TOO_MANY_REQUESTS, limitedResponse.getStatus());

    assertNotNull(limitedResponse.getContentType());
    assertTrue(
        MediaType.parseMediaType(limitedResponse.getContentType())
            .equalsTypeAndSubtype(MediaType.APPLICATION_JSON),
        "Content-Type should be application/json but was " + limitedResponse.getContentType());

    assertEquals(EXPECTED_BODY, limitedResponse.getContentAsString());

    // sendError would record an error message on the response and leave the body to the
    // container's error page handling; the filter must write the response itself.
    assertNull(limitedResponse.getErrorMessage(),
        "The filter must not use sendError when the rate limit is exceeded");

    // The filter chain must not continue for the limited request, nor must it authenticate it.
    verify(filterChain, never()).doFilter(limitedRequest, limitedResponse);
    verify(filterChain, times(1)).doFilter(any(), any());
    verify(userTokenAuthUtil, never()).storeUserToken(limitedRequest, userToken);
    verify(userTokenAuditUtil, never()).audit(limitedRequest, userToken);
    assertNull(SecurityContextHolder.getContext().getAuthentication());
  }

  private static MockHttpServletRequest newRequest(String token) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/openapi/v1/apps");
    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    return request;
  }

  private static UserToken newUserToken(String tokenPrefix, int rateLimit) {
    UserToken userToken = new UserToken();
    userToken.setId(1L);
    userToken.setUserId("apollo");
    userToken.setTokenPrefix(tokenPrefix);
    userToken.setRateLimit(rateLimit);
    return userToken;
  }
}
