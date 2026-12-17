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
package com.ctrip.framework.apollo.configservice.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ctrip.framework.apollo.configservice.service.AccessKeyServiceWithCache;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies that {@link AccessKeyUtil#extractAppIdFromRequest(HttpServletRequest)} only returns an
 * appId that is a valid cluster/namespace identifier for the {@code /configfiles/raw/} and
 * {@code /notifications/v2} routes, and returns {@code null} otherwise.
 */
class AccessKeyUtilAppIdValidationTest {

  private AccessKeyUtil accessKeyUtil;
  private HttpServletRequest request;

  @BeforeEach
  void setUp() {
    accessKeyUtil = new AccessKeyUtil(mock(AccessKeyServiceWithCache.class));
    request = mock(HttpServletRequest.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"someAppId", "some-app_1", "some.app", "1234", "_app", "-app"})
  void rawConfigFileRouteKeepsValidAppId(String validAppId) {
    when(request.getServletPath())
        .thenReturn("/configfiles/raw/" + validAppId + "/default/application");

    assertThat(accessKeyUtil.extractAppIdFromRequest(request)).isEqualTo(validAppId);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", ".", "..", ".hidden", "some app", "some$app", "some@app", "some:app",
      "some;app", "some%app", "some*app", "<script>", "some\tapp"})
  void rawConfigFileRouteReturnsNullForInvalidAppId(String invalidAppId) {
    when(request.getServletPath())
        .thenReturn("/configfiles/raw/" + invalidAppId + "/default/application");

    assertThat(accessKeyUtil.extractAppIdFromRequest(request)).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"someAppId", "some-app_1", "some.app", "1234", "_app", "-app"})
  void notificationsRouteKeepsValidAppId(String validAppId) {
    when(request.getServletPath()).thenReturn("/notifications/v2");
    when(request.getParameter("appId")).thenReturn(validAppId);

    assertThat(accessKeyUtil.extractAppIdFromRequest(request)).isEqualTo(validAppId);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", ".", "..", ".hidden", "some app", "some$app", "some@app", "some:app",
      "some;app", "some%app", "some*app", "<script>", "some\tapp", "some/app"})
  void notificationsRouteReturnsNullForInvalidAppId(String invalidAppId) {
    when(request.getServletPath()).thenReturn("/notifications/v2");
    when(request.getParameter("appId")).thenReturn(invalidAppId);

    assertThat(accessKeyUtil.extractAppIdFromRequest(request)).isNull();
  }

  @Test
  void notificationsRouteReturnsNullWhenAppIdParameterIsMissing() {
    when(request.getServletPath()).thenReturn("/notifications/v2");
    when(request.getParameter("appId")).thenReturn(null);

    assertThat(accessKeyUtil.extractAppIdFromRequest(request)).isNull();
  }
}
