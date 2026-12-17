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
package com.ctrip.framework.apollo.configservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ctrip.framework.apollo.biz.config.BizConfig;
import com.ctrip.framework.apollo.biz.repository.GrayReleaseRuleRepository;
import com.ctrip.framework.apollo.biz.service.ReleaseMessageService;
import com.ctrip.framework.apollo.biz.service.ReleaseService;
import com.ctrip.framework.apollo.configservice.filter.ClientAuthenticationFilter;
import com.ctrip.framework.apollo.configservice.service.AccessKeyServiceWithCache;
import com.ctrip.framework.apollo.configservice.util.AccessKeyUtil;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;

/**
 * The deprecated v1 notification API ({@code /notifications}) is still served by
 * {@code NotificationController}, so it has to be protected by the client authentication filter
 * exactly like {@code /notifications/v2}: the filter must be registered for it, and the appId must
 * be extracted (and validated) from the request so that the access key check can be performed.
 */
@RunWith(MockitoJUnitRunner.class)
public class NotificationV1ClientAuthenticationTest {

  @Mock
  private BizConfig bizConfig;
  @Mock
  private ReleaseService releaseService;
  @Mock
  private ReleaseMessageService releaseMessageService;
  @Mock
  private GrayReleaseRuleRepository grayReleaseRuleRepository;
  @Mock
  private MeterRegistry meterRegistry;
  @Mock
  private AccessKeyServiceWithCache accessKeyServiceWithCache;
  @Mock
  private HttpServletRequest request;

  private AccessKeyUtil accessKeyUtil;
  private ConfigServiceAutoConfiguration configServiceAutoConfiguration;

  @Before
  public void setUp() {
    accessKeyUtil = new AccessKeyUtil(accessKeyServiceWithCache);
    configServiceAutoConfiguration = new ConfigServiceAutoConfiguration(bizConfig, releaseService,
        releaseMessageService, grayReleaseRuleRepository, meterRegistry);
  }

  @Test
  public void testClientAuthenticationFilterShouldCoverNotificationV1Paths() {
    FilterRegistrationBean<ClientAuthenticationFilter> filterRegistrationBean =
        configServiceAutoConfiguration.clientAuthenticationFilter(accessKeyUtil);

    assertThat(filterRegistrationBean.getUrlPatterns()).contains("/notifications",
        "/notifications/*");
  }

  @Test
  public void testExtractAppIdFromNotificationV1Request() {
    when(request.getServletPath()).thenReturn("/notifications");
    when(request.getParameter("appId")).thenReturn("someAppId");

    String appId = accessKeyUtil.extractAppIdFromRequest(request);

    assertThat(appId).isEqualTo("someAppId");
  }

  @Test
  public void testExtractAppIdFromNotificationV1RequestWithSubPath() {
    when(request.getServletPath()).thenReturn("/notifications/");
    when(request.getParameter("appId")).thenReturn("someAppId");

    String appId = accessKeyUtil.extractAppIdFromRequest(request);

    assertThat(appId).isEqualTo("someAppId");
  }

  @Test
  public void testExtractAppIdFromNotificationV1RequestShouldRejectAppIdWithTrailingSpace() {
    when(request.getServletPath()).thenReturn("/notifications");
    when(request.getParameter("appId")).thenReturn("mysql.example.test ");

    String appId = accessKeyUtil.extractAppIdFromRequest(request);

    assertThat(appId).isNull();
    // the null result must come from validating the appId parameter, not from the v1 path being
    // ignored altogether
    verify(request).getParameter("appId");
  }

  @Test
  public void testExtractAppIdFromNotificationV1RequestShouldRejectMissingAppId() {
    when(request.getServletPath()).thenReturn("/notifications");
    when(request.getParameter("appId")).thenReturn(null);

    String appId = accessKeyUtil.extractAppIdFromRequest(request);

    assertThat(appId).isNull();
    verify(request).getParameter("appId");
  }
}
