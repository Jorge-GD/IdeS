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
package com.ctrip.framework.apollo.openapi.server.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ctrip.framework.apollo.common.dto.ItemDTO;
import com.ctrip.framework.apollo.openapi.model.OpenItemDTO;
import com.ctrip.framework.apollo.portal.environment.Env;
import com.ctrip.framework.apollo.portal.service.ItemService;
import com.ctrip.framework.apollo.portal.service.NamespaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.HttpStatusCodeException;

/**
 * Verifies how {@link ServerItemOpenApiService#createOrUpdateItem} reacts when the lookup of the
 * existing item fails with an {@link HttpStatusCodeException}.
 */
@ExtendWith(MockitoExtension.class)
class ServerItemOpenApiServiceLookupStatusTest {

  private static final String APP_ID = "app-1";
  private static final String ENV = "DEV";
  private static final String CLUSTER = "default";
  private static final String NAMESPACE = "application";
  private static final String KEY = "timeout";

  @Mock
  private ItemService itemService;

  @Mock
  private NamespaceService namespaceService;

  private ServerItemOpenApiService service;

  @BeforeEach
  void setUp() {
    service = new ServerItemOpenApiService(itemService, namespaceService);
  }

  @Test
  void createOrUpdateItemShouldCreateWhenLookupFailsWithNotFound() {
    when(itemService.loadItem(Env.valueOf(ENV), APP_ID, CLUSTER, NAMESPACE, KEY))
        .thenThrow(statusException(HttpStatus.NOT_FOUND));
    OpenItemDTO request = new OpenItemDTO().key(KEY).value("100");

    service.createOrUpdateItem(APP_ID, ENV, CLUSTER, NAMESPACE, request, "operator");

    verify(itemService).createItem(eq(APP_ID), eq(Env.valueOf(ENV)), eq(CLUSTER), eq(NAMESPACE),
        any(ItemDTO.class));
    verify(itemService, never()).updateItem(any(), any(), any(), any(), any());
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 403, 409, 500, 503})
  void createOrUpdateItemShouldPropagateOtherStatusCodesFromLookup(int statusCode) {
    HttpStatusCodeException lookupFailure = statusException(HttpStatus.valueOf(statusCode));
    when(itemService.loadItem(Env.valueOf(ENV), APP_ID, CLUSTER, NAMESPACE, KEY))
        .thenThrow(lookupFailure);
    OpenItemDTO request = new OpenItemDTO().key(KEY).value("100");

    assertThatThrownBy(
        () -> service.createOrUpdateItem(APP_ID, ENV, CLUSTER, NAMESPACE, request, "operator"))
        .isSameAs(lookupFailure);

    verify(itemService, never()).createItem(any(), any(), any(), any(), any());
    verify(itemService, never()).updateItem(any(), any(), any(), any(), any());
  }

  private static HttpStatusCodeException statusException(HttpStatus status) {
    if (status.is4xxClientError()) {
      return HttpClientErrorException.create(status, status.getReasonPhrase(), HttpHeaders.EMPTY,
          new byte[0], null);
    }
    return HttpServerErrorException.create(status, status.getReasonPhrase(), HttpHeaders.EMPTY,
        new byte[0], null);
  }
}
