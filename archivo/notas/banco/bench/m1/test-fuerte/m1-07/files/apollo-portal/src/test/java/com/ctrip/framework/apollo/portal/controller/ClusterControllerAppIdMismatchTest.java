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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

import com.ctrip.framework.apollo.common.dto.ClusterDTO;
import com.ctrip.framework.apollo.common.exception.BadRequestException;
import com.ctrip.framework.apollo.portal.entity.bo.UserInfo;
import com.ctrip.framework.apollo.portal.service.ClusterService;
import com.ctrip.framework.apollo.portal.spi.UserInfoHolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/**
 * The legacy cluster creation API must reject requests whose path appId differs from the appId in
 * the payload, before anything is persisted.
 */
@SuppressWarnings("deprecation")
@ExtendWith(MockitoExtension.class)
class ClusterControllerAppIdMismatchTest {

  @Mock
  private ClusterService clusterService;

  @Mock
  private UserInfoHolder userInfoHolder;

  private ClusterController clusterController;

  @BeforeEach
  void setUp() {
    clusterController = new ClusterController(clusterService, userInfoHolder);
    lenient().when(userInfoHolder.getUser()).thenReturn(new UserInfo("apollo"));
  }

  @Test
  void createClusterShouldRejectWhenPathAppIdDiffersFromPayloadAppId() {
    ClusterDTO payload = new ClusterDTO();
    payload.setAppId("OtherApp");
    payload.setName("sampleCluster");

    assertThatThrownBy(() -> clusterController.createCluster("SampleApp", "DEV", payload))
        .isInstanceOf(BadRequestException.class)
        .hasMessageContaining(
            "AppId not equal. AppId in path = SampleApp, AppId in payload = OtherApp")
        .satisfies(e -> assertThat(((BadRequestException) e).getHttpStatus())
            .isEqualTo(HttpStatus.BAD_REQUEST));

    verifyNoInteractions(clusterService);
  }

  @Test
  void createClusterShouldRejectWhenPayloadAppIdIsMissing() {
    ClusterDTO payload = new ClusterDTO();
    payload.setName("sampleCluster");

    assertThatThrownBy(() -> clusterController.createCluster("SampleApp", "DEV", payload))
        .isInstanceOf(BadRequestException.class)
        .hasMessageContaining(
            "AppId not equal. AppId in path = SampleApp, AppId in payload = null");

    verifyNoInteractions(clusterService);
  }

  @Test
  void createClusterShouldDelegateWhenAppIdsMatch() {
    ClusterDTO payload = new ClusterDTO();
    payload.setAppId("SampleApp");
    payload.setName("sampleCluster");
    lenient().when(clusterService.createCluster(any(), any(), any())).thenReturn(payload);

    ClusterDTO result = clusterController.createCluster("SampleApp", "DEV", payload);

    assertThat(result).isSameAs(payload);
  }
}
