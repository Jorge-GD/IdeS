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
package com.ctrip.framework.apollo.openapi.v1.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ctrip.framework.apollo.common.dto.GrayReleaseRuleDTO;
import com.ctrip.framework.apollo.openapi.model.OpenGrayReleaseRuleDTO;
import com.ctrip.framework.apollo.portal.component.UnifiedPermissionValidator;
import com.ctrip.framework.apollo.portal.component.UserIdentityContextHolder;
import com.ctrip.framework.apollo.portal.component.config.PortalConfig;
import com.ctrip.framework.apollo.portal.constant.UserIdentityConstants;
import com.ctrip.framework.apollo.portal.environment.Env;
import com.ctrip.framework.apollo.portal.service.NamespaceBranchService;
import com.ctrip.framework.apollo.portal.service.ReleaseService;
import com.ctrip.framework.apollo.portal.spi.UserInfoHolder;
import com.ctrip.framework.apollo.portal.spi.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;

/**
 * Reading the gray release rules of a namespace branch exposes configuration targeting data, so
 * both namespace branch controllers (the legacy portal WebAPI one and the OpenAPI v1 one) must
 * deny the request, without reaching {@link NamespaceBranchService}, whenever the configuration has
 * to be hidden from the current user.
 */
class NamespaceBranchGrayRulesAccessTest {

  private static final String APP_ID = "sample-app";
  private static final String ENV = "DEV";
  private static final String CLUSTER = "default";
  private static final String NAMESPACE = "application";
  private static final String BRANCH = "gray-release";
  private static final String ACCESS_DENIED_MESSAGE = "Access is denied";

  @AfterEach
  void tearDown() {
    UserIdentityContextHolder.clear();
  }

  @Nested
  @ExtendWith(MockitoExtension.class)
  @MockitoSettings(strictness = Strictness.LENIENT)
  class LegacyPortalController {

    @Mock
    private ReleaseService releaseService;
    @Mock
    private NamespaceBranchService namespaceBranchService;
    @Mock
    private ApplicationEventPublisher publisher;
    @Mock
    private PortalConfig portalConfig;
    @Mock
    private UnifiedPermissionValidator unifiedPermissionValidator;
    @Mock
    private UserInfoHolder userInfoHolder;

    private com.ctrip.framework.apollo.portal.controller.NamespaceBranchController controller;

    @BeforeEach
    void setUp() {
      controller = new com.ctrip.framework.apollo.portal.controller.NamespaceBranchController(
          releaseService, namespaceBranchService, publisher, portalConfig,
          unifiedPermissionValidator, userInfoHolder);
    }

    @Test
    void getBranchGrayRulesShouldDenyAccessWhenConfigIsHiddenFromCurrentUser() {
      when(unifiedPermissionValidator.shouldHideConfigToCurrentUser(APP_ID, ENV, CLUSTER,
          NAMESPACE)).thenReturn(true);

      assertThatThrownBy(
          () -> controller.getBranchGrayRules(APP_ID, ENV, CLUSTER, NAMESPACE, BRANCH))
              .isInstanceOf(AccessDeniedException.class).hasMessage(ACCESS_DENIED_MESSAGE);

      verifyNoInteractions(namespaceBranchService);
    }

    @Test
    void getBranchGrayRulesShouldReturnRulesWhenConfigIsVisibleToCurrentUser() {
      GrayReleaseRuleDTO rules = new GrayReleaseRuleDTO(APP_ID, CLUSTER, NAMESPACE, BRANCH);
      when(unifiedPermissionValidator.shouldHideConfigToCurrentUser(APP_ID, ENV, CLUSTER,
          NAMESPACE)).thenReturn(false);
      when(namespaceBranchService.findBranchGrayRules(APP_ID, Env.DEV, CLUSTER, NAMESPACE, BRANCH))
          .thenReturn(rules);

      assertThat(controller.getBranchGrayRules(APP_ID, ENV, CLUSTER, NAMESPACE, BRANCH))
          .isSameAs(rules);
    }
  }

  @Nested
  @ExtendWith(MockitoExtension.class)
  @MockitoSettings(strictness = Strictness.LENIENT)
  class OpenApiV1Controller {

    @Mock
    private UnifiedPermissionValidator unifiedPermissionValidator;
    @Mock
    private ReleaseService releaseService;
    @Mock
    private NamespaceBranchService namespaceBranchService;
    @Mock
    private UserService userService;
    @Mock
    private UserInfoHolder userInfoHolder;
    @Mock
    private PortalConfig portalConfig;
    @Mock
    private ApplicationEventPublisher publisher;

    private NamespaceBranchController controller;

    @BeforeEach
    void setUp() {
      controller = new NamespaceBranchController(unifiedPermissionValidator, releaseService,
          namespaceBranchService, userService, userInfoHolder, portalConfig, publisher);
    }

    @Test
    void getBranchGrayRulesShouldDenyPortalUserWhenConfigIsHidden() {
      UserIdentityContextHolder.setAuthType(UserIdentityConstants.USER);
      when(unifiedPermissionValidator.shouldHideConfigToCurrentUser(APP_ID, ENV, CLUSTER,
          NAMESPACE)).thenReturn(true);

      assertThatThrownBy(
          () -> controller.getBranchGrayRules(APP_ID, ENV, CLUSTER, NAMESPACE, BRANCH))
              .isInstanceOf(AccessDeniedException.class).hasMessage(ACCESS_DENIED_MESSAGE);

      verifyNoInteractions(namespaceBranchService);
    }

    @Test
    void getBranchGrayRulesShouldDenyUserTokenWhenConfigIsHidden() {
      UserIdentityContextHolder.setAuthType(UserIdentityConstants.USER_TOKEN);
      when(unifiedPermissionValidator.shouldHideConfigToCurrentUser(APP_ID, ENV, CLUSTER,
          NAMESPACE)).thenReturn(true);

      assertThatThrownBy(
          () -> controller.getBranchGrayRules(APP_ID, ENV, CLUSTER, NAMESPACE, BRANCH))
              .isInstanceOf(AccessDeniedException.class).hasMessage(ACCESS_DENIED_MESSAGE);

      verifyNoInteractions(namespaceBranchService);
    }

    @Test
    void getBranchGrayRulesShouldReturnRulesForPortalUserWhenConfigIsVisible() {
      UserIdentityContextHolder.setAuthType(UserIdentityConstants.USER);
      when(unifiedPermissionValidator.shouldHideConfigToCurrentUser(APP_ID, ENV, CLUSTER,
          NAMESPACE)).thenReturn(false);
      when(namespaceBranchService.findBranchGrayRules(APP_ID, Env.DEV, CLUSTER, NAMESPACE, BRANCH))
          .thenReturn(new GrayReleaseRuleDTO(APP_ID, CLUSTER, NAMESPACE, BRANCH));

      ResponseEntity<OpenGrayReleaseRuleDTO> response =
          controller.getBranchGrayRules(APP_ID, ENV, CLUSTER, NAMESPACE, BRANCH);

      assertThat(response.getBody()).isNotNull();
      verify(namespaceBranchService).findBranchGrayRules(APP_ID, Env.DEV, CLUSTER, NAMESPACE,
          BRANCH);
    }

    /**
     * The consumer (open platform token) validator does not support the hide-config check and
     * throws on it, so consumers must never be routed through it.
     */
    @Test
    void getBranchGrayRulesShouldNotConsultHideConfigCheckForConsumer() {
      UserIdentityContextHolder.setAuthType(UserIdentityConstants.CONSUMER);
      when(unifiedPermissionValidator.shouldHideConfigToCurrentUser(APP_ID, ENV, CLUSTER,
          NAMESPACE)).thenThrow(new UnsupportedOperationException("Not supported operation"));
      when(namespaceBranchService.findBranchGrayRules(APP_ID, Env.DEV, CLUSTER, NAMESPACE, BRANCH))
          .thenReturn(new GrayReleaseRuleDTO(APP_ID, CLUSTER, NAMESPACE, BRANCH));

      ResponseEntity<OpenGrayReleaseRuleDTO> response =
          controller.getBranchGrayRules(APP_ID, ENV, CLUSTER, NAMESPACE, BRANCH);

      assertThat(response.getBody()).isNotNull();
      verify(unifiedPermissionValidator, never()).shouldHideConfigToCurrentUser(APP_ID, ENV,
          CLUSTER, NAMESPACE);
    }
  }
}
