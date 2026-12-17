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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ctrip.framework.apollo.common.entity.App;
import com.ctrip.framework.apollo.openapi.model.OpenAppDTO;
import com.ctrip.framework.apollo.openapi.repository.ConsumerAuditRepository;
import com.ctrip.framework.apollo.openapi.repository.ConsumerRepository;
import com.ctrip.framework.apollo.openapi.repository.ConsumerRoleRepository;
import com.ctrip.framework.apollo.openapi.repository.ConsumerTokenRepository;
import com.ctrip.framework.apollo.openapi.server.service.AppOpenApiService;
import com.ctrip.framework.apollo.openapi.service.ConsumerService;
import com.ctrip.framework.apollo.openapi.util.ConsumerAuthUtil;
import com.ctrip.framework.apollo.portal.component.PortalSettings;
import com.ctrip.framework.apollo.portal.component.UserIdentityContextHolder;
import com.ctrip.framework.apollo.portal.constant.PermissionType;
import com.ctrip.framework.apollo.portal.constant.UserIdentityConstants;
import com.ctrip.framework.apollo.portal.entity.bo.UserInfo;
import com.ctrip.framework.apollo.portal.entity.po.Permission;
import com.ctrip.framework.apollo.portal.environment.Env;
import com.ctrip.framework.apollo.portal.repository.PermissionRepository;
import com.ctrip.framework.apollo.portal.repository.RolePermissionRepository;
import com.ctrip.framework.apollo.portal.repository.RoleRepository;
import com.ctrip.framework.apollo.portal.service.AppService;
import com.ctrip.framework.apollo.portal.service.ClusterService;
import com.ctrip.framework.apollo.portal.service.RoleInitializationService;
import com.ctrip.framework.apollo.portal.service.RolePermissionService;
import com.ctrip.framework.apollo.portal.service.SystemRoleManagerService;
import com.ctrip.framework.apollo.portal.spi.UserInfoHolder;
import com.ctrip.framework.apollo.portal.spi.UserService;
import com.google.gson.Gson;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Verifies that creating an application in an environment ({@code POST /apps/envs/{env}} in the
 * Portal WebAPI and {@code POST /openapi/v1/apps/envs/{env}} in OpenAPI v1) authorizes the portal
 * user against the application id received in the request: users that neither hold the global
 * create-application permission nor are admin of that application get HTTP 403, while app admins
 * and users with the create-application permission are let through.
 *
 * <p>
 * Real permission validators are used; only the role/permission lookups below them are mocked, so
 * the test does not depend on which validator method the controllers call.
 */
@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
class CreateAppInEnvAuthorizationTest {

  private static final String USER_ID = "portal-user";
  private static final String APP_ID = "demo";
  private static final String OTHER_APP_ID = "other-app";
  private static final String ENV = "DEV";

  private static final String PORTAL_URL = "/apps/envs/{env}";
  private static final String OPENAPI_URL = "/openapi/v1/apps/envs/{env}";

  @Autowired
  private MockMvc mockMvc;

  // Only the lookups below the permission validators are controlled by this test.
  @MockitoBean
  private RolePermissionService rolePermissionService;
  @MockitoBean
  private SystemRoleManagerService systemRoleManagerService;
  @MockitoBean
  private UserInfoHolder userInfoHolder;

  // Same collaborators mocked by AppControllerParamBindLowLevelTest to satisfy context wiring.
  @MockitoBean
  private AppService appService;
  @MockitoBean
  private AppOpenApiService appOpenApiService;
  @MockitoBean
  private RoleInitializationService roleInitializationService;
  @MockitoBean
  private PortalSettings portalSettings;
  @MockitoBean
  private ClusterService clusterService;
  @MockitoBean
  private ConsumerAuthUtil consumerAuthUtil;
  @MockitoBean
  private ConsumerService consumerService;
  @MockitoBean
  private UserService userService;
  @MockitoBean
  private PermissionRepository permissionRepository;
  @MockitoBean
  private RolePermissionRepository rolePermissionRepository;
  @MockitoBean
  private RoleRepository roleRepository;
  @MockitoBean
  private ConsumerTokenRepository consumerTokenRepository;
  @MockitoBean
  private ConsumerRepository consumerRepository;
  @MockitoBean
  private ConsumerAuditRepository consumerAuditRepository;
  @MockitoBean
  private ConsumerRoleRepository consumerRoleRepository;

  private final Gson gson = new Gson();

  @BeforeEach
  void setUp() {
    UserIdentityContextHolder.setAuthType(UserIdentityConstants.USER);
    SecurityContextHolder.clearContext();
    SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
        USER_ID, "N/A", AuthorityUtils.NO_AUTHORITIES));

    UserInfo currentUser = new UserInfo();
    currentUser.setUserId(USER_ID);
    when(userInfoHolder.getUser()).thenReturn(currentUser);

    // the current user has no permission at all unless a test grants it
    when(rolePermissionService.isSuperAdmin(anyString())).thenReturn(false);
    when(rolePermissionService.hasAnyPermission(anyString(), any())).thenReturn(false);
    when(rolePermissionService.userHasPermission(anyString(), anyString(), anyString()))
        .thenReturn(false);
    when(systemRoleManagerService.hasCreateApplicationPermission(anyString())).thenReturn(false);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
    UserIdentityContextHolder.setAuthType(null);
    reset(appService, appOpenApiService, roleInitializationService);
  }

  // ---------------------------------------------------------------------------------------------
  // Portal WebAPI: POST /apps/envs/{env}
  // ---------------------------------------------------------------------------------------------

  @Test
  void portalCreate_shouldReturn403_whenUserHasNeitherCreatePermissionNorAppAdminRole()
      throws Exception {
    mockMvc.perform(post(PORTAL_URL, ENV).contentType(MediaType.APPLICATION_JSON)
        .content(portalAppJson(APP_ID))).andExpect(status().isForbidden());

    verify(appService, never()).createAppInRemote(any(Env.class), any(App.class), anyString());
    verify(roleInitializationService, never()).initNamespaceSpecificEnvRoles(anyString(),
        anyString(), anyString(), anyString());
  }

  @Test
  void portalCreate_shouldReturn403_whenUserIsAdminOfAnotherAppOnly() throws Exception {
    grantAppAdmin(OTHER_APP_ID);

    mockMvc.perform(post(PORTAL_URL, ENV).contentType(MediaType.APPLICATION_JSON)
        .content(portalAppJson(APP_ID))).andExpect(status().isForbidden());

    verify(appService, never()).createAppInRemote(any(Env.class), any(App.class), anyString());
  }

  @Test
  void portalCreate_shouldAllowAppAdmin() throws Exception {
    grantAppAdmin(APP_ID);

    mockMvc.perform(post(PORTAL_URL, ENV).contentType(MediaType.APPLICATION_JSON)
        .content(portalAppJson(APP_ID))).andExpect(status().isOk());

    verify(appService, times(1)).createAppInRemote(eq(Env.valueOf(ENV)), any(App.class),
        eq(USER_ID));
  }

  @Test
  void portalCreate_shouldAllowUserWithCreateApplicationPermission() throws Exception {
    grantCreateApplication();

    mockMvc.perform(post(PORTAL_URL, ENV).contentType(MediaType.APPLICATION_JSON)
        .content(portalAppJson(APP_ID))).andExpect(status().isOk());

    verify(appService, times(1)).createAppInRemote(eq(Env.valueOf(ENV)), any(App.class),
        eq(USER_ID));
  }

  // ---------------------------------------------------------------------------------------------
  // OpenAPI v1: POST /openapi/v1/apps/envs/{env}
  // ---------------------------------------------------------------------------------------------

  @Test
  void openApiCreate_shouldReturn403_whenUserHasNeitherCreatePermissionNorAppAdminRole()
      throws Exception {
    mockMvc.perform(post(OPENAPI_URL, ENV).contentType(MediaType.APPLICATION_JSON)
        .content(openApiAppJson(APP_ID))).andExpect(status().isForbidden());

    verify(appOpenApiService, never()).createAppInEnv(anyString(), any(OpenAppDTO.class),
        anyString());
  }

  @Test
  void openApiCreate_shouldReturn403_whenUserIsAdminOfAnotherAppOnly() throws Exception {
    grantAppAdmin(OTHER_APP_ID);

    mockMvc.perform(post(OPENAPI_URL, ENV).contentType(MediaType.APPLICATION_JSON)
        .content(openApiAppJson(APP_ID))).andExpect(status().isForbidden());

    verify(appOpenApiService, never()).createAppInEnv(anyString(), any(OpenAppDTO.class),
        anyString());
  }

  @Test
  void openApiCreate_shouldAllowAppAdmin() throws Exception {
    grantAppAdmin(APP_ID);

    mockMvc.perform(post(OPENAPI_URL, ENV).contentType(MediaType.APPLICATION_JSON)
        .content(openApiAppJson(APP_ID))).andExpect(status().isOk());

    verify(appOpenApiService, times(1)).createAppInEnv(eq(ENV), any(OpenAppDTO.class),
        eq(USER_ID));
  }

  @Test
  void openApiCreate_shouldAllowUserWithCreateApplicationPermission() throws Exception {
    grantCreateApplication();

    mockMvc.perform(post(OPENAPI_URL, ENV).contentType(MediaType.APPLICATION_JSON)
        .content(openApiAppJson(APP_ID))).andExpect(status().isOk());

    verify(appOpenApiService, times(1)).createAppInEnv(eq(ENV), any(OpenAppDTO.class),
        eq(USER_ID));
  }

  // ---------------------------------------------------------------------------------------------
  // helpers
  // ---------------------------------------------------------------------------------------------

  /** The user holds the ASSIGN_ROLE permission (i.e. the AppAdmin role) of {@code appId} only. */
  private void grantAppAdmin(String appId) {
    when(rolePermissionService.hasAnyPermission(eq(USER_ID), ArgumentMatchers.<List<Permission>>any()))
        .thenAnswer(invocation -> {
          List<Permission> required = invocation.getArgument(1);
          return required != null && required.stream()
              .anyMatch(p -> PermissionType.ASSIGN_ROLE.equals(p.getPermissionType())
                  && appId.equals(p.getTargetId()));
        });
    when(rolePermissionService.userHasPermission(eq(USER_ID), eq(PermissionType.ASSIGN_ROLE),
        eq(appId))).thenReturn(true);
  }

  /** The user holds the global CreateApplication permission, but no role on any app. */
  private void grantCreateApplication() {
    when(systemRoleManagerService.hasCreateApplicationPermission(USER_ID)).thenReturn(true);
    when(rolePermissionService.userHasPermission(eq(USER_ID),
        eq(PermissionType.CREATE_APPLICATION), anyString())).thenReturn(true);
  }

  private String portalAppJson(String appId) {
    App app = new App();
    app.setAppId(appId);
    app.setName(appId + "-name");
    app.setOwnerName("owner");
    app.setOwnerEmail("owner@example.com");
    app.setOrgId("org-1");
    app.setOrgName("Org");
    return gson.toJson(app);
  }

  private String openApiAppJson(String appId) {
    OpenAppDTO dto = new OpenAppDTO();
    dto.setAppId(appId);
    dto.setName(appId + "-name");
    dto.setOwnerName("owner");
    dto.setOwnerEmail("owner@example.com");
    dto.setOrgId("org-1");
    dto.setOrgName("Org");
    return gson.toJson(dto);
  }
}
