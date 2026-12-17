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
package com.ctrip.framework.apollo.portal.controller;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ctrip.framework.apollo.ControllableAuthorizationConfiguration;
import com.ctrip.framework.apollo.portal.PortalApplication;
import com.ctrip.framework.apollo.portal.api.AdminServiceAPI;
import com.ctrip.framework.apollo.portal.constant.PermissionType;
import com.ctrip.framework.apollo.portal.entity.bo.UserInfo;
import com.ctrip.framework.apollo.portal.entity.po.Permission;
import com.ctrip.framework.apollo.portal.environment.Env;
import com.ctrip.framework.apollo.portal.service.NamespaceService;
import com.ctrip.framework.apollo.portal.service.RolePermissionService;
import com.ctrip.framework.apollo.portal.spi.UserInfoHolder;
import jakarta.annotation.PostConstruct;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

/**
 * Regression test: the legacy portal endpoint
 * {@code POST /apps/{appId}/envs/{env}/clusters/{clusterName}/missing-namespaces} creates the
 * missing namespaces of an application in the admin service, yet it did not check any permission.
 * Its sibling {@code POST /apps/{appId}/namespaces} and the OpenAPI v1 handler of the same
 * operation both require {@code hasCreateNamespacePermission(appId)}, so a Portal user without
 * the create-namespace permission of the app must receive {@code 403 Forbidden}.
 *
 * <p>
 * The {@code ControllableAuthorizationConfiguration} replaces {@link UserInfoHolder} and
 * {@link RolePermissionService} with mocks, so the permissions of each user are stubbed through
 * {@code rolePermissionService.hasAnyPermission(...)} (the method the user permission validator
 * uses); an unstubbed user has no permission at all. {@link AdminServiceAPI.NamespaceAPI} and
 * {@link NamespaceService} are {@code @MockitoBean}s so the request completes without a live
 * admin-service; the security-relevant fact is whether the authorization layer blocks the request
 * before the backend is reached. The mocks are {@code @MockitoBean}s (not a nested
 * {@code @Configuration} class) on purpose: a nested {@code @Configuration} in this package would
 * be picked up by the portal's component scan and poison every other portal test context.
 */
@RunWith(SpringJUnit4ClassRunner.class)
@SpringBootTest(classes = {PortalApplication.class, ControllableAuthorizationConfiguration.class},
    webEnvironment = WebEnvironment.RANDOM_PORT)
public class NamespaceControllerCreateMissingNamespacesAuthTest {

  private static final String APP_ID = "missing-ns-app";
  private static final String OTHER_APP_ID = "some-other-app";
  private static final String ENV = "LOCAL";
  private static final String CLUSTER = "default";
  private static final String PATH =
      "/apps/{appId}/envs/{env}/clusters/{clusterName}/missing-namespaces";

  protected RestTemplate restTemplate = new RestTemplate();

  @Value("${local.server.port}")
  int port;

  @Autowired
  private UserInfoHolder userInfoHolder;
  @Autowired
  private RolePermissionService rolePermissionService;
  @MockitoBean
  private AdminServiceAPI.NamespaceAPI namespaceAPI;
  @MockitoBean
  private NamespaceService namespaceService;

  @PostConstruct
  private void postConstruct() {
    System.setProperty("spring.profiles.active", "test");
    restTemplate.setErrorHandler(new DefaultResponseErrorHandler());
  }

  protected String url(String path) {
    return "http://localhost:" + port + path;
  }

  private void setUserId(String userId) {
    UserInfo userInfo = new UserInfo();
    userInfo.setUserId(userId);
    when(userInfoHolder.getUser()).thenReturn(userInfo);
  }

  private HttpEntity<String> emptyJsonEntity() {
    HttpHeaders headers = new HttpHeaders();
    headers.set("Content-Type", "application/json");
    return new HttpEntity<>(headers);
  }

  private static boolean hasCreateNamespaceFor(List<Permission> permissions, String targetAppId) {
    return permissions != null && permissions.stream()
        .anyMatch(p -> PermissionType.CREATE_NAMESPACE.equals(p.getPermissionType())
            && targetAppId.equals(p.getTargetId()));
  }

  private void grantCreateNamespace(String userId, String targetAppId) {
    when(rolePermissionService.hasAnyPermission(eq(userId),
        argThat(perms -> hasCreateNamespaceFor(perms, targetAppId)))).thenReturn(true);
  }

  private void assertForbiddenAndBackendUntouched(String userId) {
    setUserId(userId);
    try {
      restTemplate.postForEntity(url(PATH), emptyJsonEntity(), String.class, APP_ID, ENV, CLUSTER);
      fail("POST missing-namespaces must reject a user without create-namespace permission");
    } catch (HttpClientErrorException e) {
      assertEquals(HttpStatus.FORBIDDEN, e.getStatusCode());
    }
    verify(namespaceAPI, never()).getAppNamespaces(any(), any());
    verify(namespaceAPI, never()).createMissingAppNamespace(any(), any());
    verify(namespaceService, never()).findNamespaces(any(), any(), any());
  }

  /**
   * The fix: a user holding no create-namespace permission must get 403, and the request must not
   * reach the admin service. On the unfixed code the request is served (the backend is queried),
   * so this test fails.
   */
  @Test
  public void createMissingNamespaces_isForbiddenForUnprivilegedUser() {
    assertForbiddenAndBackendUntouched("xxx");
  }

  /**
   * The permission is scoped to the appId in the path: holding create-namespace on a different app
   * is not enough.
   */
  @Test
  public void createMissingNamespaces_isForbiddenForCreateNamespaceHolderOfAnotherApp() {
    grantCreateNamespace("other-app-creator", OTHER_APP_ID);
    assertForbiddenAndBackendUntouched("other-app-creator");
  }

  /**
   * Positive control: a user with the create-namespace permission of the app still gets through to
   * the backend.
   */
  @Test
  public void createMissingNamespaces_isAllowedForCreateNamespaceHolderOfTheApp() {
    grantCreateNamespace("app-ns-creator", APP_ID);
    setUserId("app-ns-creator");
    when(namespaceAPI.getAppNamespaces(APP_ID, Env.valueOf(ENV)))
        .thenReturn(Collections.emptyList());
    when(namespaceService.findNamespaces(APP_ID, Env.valueOf(ENV), CLUSTER))
        .thenReturn(Collections.emptyList());

    ResponseEntity<String> resp =
        restTemplate.postForEntity(url(PATH), emptyJsonEntity(), String.class, APP_ID, ENV, CLUSTER);

    assertEquals(HttpStatus.OK, resp.getStatusCode());
    verify(namespaceAPI, times(1)).getAppNamespaces(APP_ID, Env.valueOf(ENV));
  }
}
