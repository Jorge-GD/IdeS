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
package com.ctrip.framework.apollo.configservice.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.ctrip.framework.apollo.biz.entity.AccessKey;
import com.ctrip.framework.apollo.biz.repository.AccessKeyRepository;
import com.ctrip.framework.apollo.common.constants.AccessKeyMode;
import com.ctrip.framework.apollo.configservice.service.AccessKeyServiceWithCache;
import com.ctrip.framework.apollo.configservice.service.AppNamespaceServiceWithCache;
import com.ctrip.framework.apollo.core.signature.Signature;
import java.net.URI;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * End-to-end check (real servlet container + {@code ClientAuthenticationFilter} + controller) that
 * the AccessKey authentication of {@code /configfiles} cannot be bypassed with dot path segments
 * in the cluster position, e.g. {@code /configfiles/json/{appId}/%2e/{namespace}}.
 *
 * <p>
 * The servlet container decodes and normalizes the path it exposes through
 * {@code getServletPath()} ({@code .../{appId}/%2e/{namespace}} becomes
 * {@code .../{appId}/{namespace}}), whereas Spring MVC still routes the original four segments to
 * the {@code /json/{appId}/{clusterName}/{namespace}} (or {@code /raw/...}) endpoint. If the appId
 * is extracted from the normalized path, {@code json}/{@code raw} is taken as the appId, that
 * "app" has no access key, and the request reaches the real app's config without any signature.
 */
public class ConfigFileAccessKeyAuthenticationIntegrationTest extends AbstractBaseIntegrationTest {

  private static final String PROTECTED_APP_ID = "accessKeyProtectedApp";
  private static final String SECRET = "someAccessKeySecret";
  private static final String PROTECTED_VALUE = "protectedValue";

  @Autowired
  private AccessKeyRepository accessKeyRepository;
  @Autowired
  private AccessKeyServiceWithCache accessKeyServiceWithCache;
  @Autowired
  private AppNamespaceServiceWithCache appNamespaceServiceWithCache;

  private AccessKey accessKey;

  @Before
  public void setUp() throws Exception {
    ReflectionTestUtils.invokeMethod(appNamespaceServiceWithCache, "reset");
    // let the assertions inspect 4xx responses instead of getting an exception
    restTemplate.setErrorHandler(response -> false);

    accessKey = new AccessKey();
    accessKey.setAppId(PROTECTED_APP_ID);
    accessKey.setSecret(SECRET);
    accessKey.setMode(AccessKeyMode.FILTER);
    accessKey.setEnabled(true);
    accessKey.setDataChangeCreatedBy("test");
    accessKey.setDataChangeLastModifiedBy("test");
    accessKey = accessKeyRepository.save(accessKey);

    waitUntilAccessKeyIsEnforced();
  }

  @After
  public void tearDown() {
    accessKeyRepository.delete(accessKey);
  }

  @Test
  @Sql(scripts = "/integration-test/test-access-key-protected-app.sql",
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/integration-test/cleanup.sql",
      executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void unsignedRequestToPlainPathIsRejected() {
    // control: proves the access key is really enforced in this test setup
    ResponseEntity<String> response =
        get("/configfiles/json/" + PROTECTED_APP_ID + "/default/application", null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  @Sql(scripts = "/integration-test/test-access-key-protected-app.sql",
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/integration-test/cleanup.sql",
      executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void signedRequestToPlainPathIsServed() {
    // control: proves the fixture is valid, so a 401 elsewhere is caused by authentication only
    String path = "/configfiles/json/" + PROTECTED_APP_ID + "/default/application";

    ResponseEntity<String> response = get(path, sign(path));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).contains(PROTECTED_VALUE);
  }

  @Test
  @Sql(scripts = "/integration-test/test-access-key-protected-app.sql",
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/integration-test/cleanup.sql",
      executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void unsignedJsonRequestWithEncodedDotClusterIsRejected() {
    assertUnsignedRequestIsUnauthorized(
        "/configfiles/json/" + PROTECTED_APP_ID + "/%2e/application");
  }

  @Test
  @Sql(scripts = "/integration-test/test-access-key-protected-app.sql",
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/integration-test/cleanup.sql",
      executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void unsignedJsonRequestWithUpperCaseEncodedDotClusterIsRejected() {
    assertUnsignedRequestIsUnauthorized(
        "/configfiles/json/" + PROTECTED_APP_ID + "/%2E/application");
  }

  @Test
  @Sql(scripts = "/integration-test/test-access-key-protected-app.sql",
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/integration-test/cleanup.sql",
      executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void unsignedRawRequestWithEncodedDotClusterIsRejected() {
    assertUnsignedRequestIsUnauthorized(
        "/configfiles/raw/" + PROTECTED_APP_ID + "/%2e/application");
  }

  @Test
  @Sql(scripts = "/integration-test/test-access-key-protected-app.sql",
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/integration-test/cleanup.sql",
      executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void unsignedJsonRequestWithLiteralDotClusterIsRejected() {
    // sent as-is (no client side normalization), e.g. `curl --path-as-is`
    assertUnsignedRequestIsUnauthorized("/configfiles/json/" + PROTECTED_APP_ID + "/./application");
  }

  @Test
  @Sql(scripts = "/integration-test/test-access-key-protected-app.sql",
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/integration-test/cleanup.sql",
      executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void requestWithEncodedDotClusterAndWrongSignatureIsRejected() {
    String path = "/configfiles/json/" + PROTECTED_APP_ID + "/%2e/application";
    HttpHeaders headers = new HttpHeaders();
    headers.set(HttpHeaders.AUTHORIZATION, "Apollo " + PROTECTED_APP_ID + ":wrongSignature");
    headers.set(Signature.HTTP_HEADER_TIMESTAMP, String.valueOf(System.currentTimeMillis()));

    ResponseEntity<String> response = get(path, headers);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(response.getBody()).doesNotContain(PROTECTED_VALUE);
  }

  @Test
  @Sql(scripts = "/integration-test/test-access-key-protected-app.sql",
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/integration-test/cleanup.sql",
      executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void signedRequestWithEncodedDotClusterIsNotRejected() {
    // control: a valid signature over the requested path must keep working
    String path = "/configfiles/json/" + PROTECTED_APP_ID + "/%2e/application";

    ResponseEntity<String> response = get(path, sign(path));

    assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.UNAUTHORIZED);
  }

  private void assertUnsignedRequestIsUnauthorized(String path) {
    ResponseEntity<String> response = get(path, null);

    assertThat(response.getStatusCode())
        .as("unsigned request to %s must not bypass AccessKey authentication", path)
        .isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(response.getBody()).doesNotContain(PROTECTED_VALUE);
  }

  private ResponseEntity<String> get(String path, HttpHeaders headers) {
    // pass a URI so the path is sent exactly as written (no re-encoding or normalization)
    return restTemplate.exchange(URI.create("http://" + getHostUrl() + path), HttpMethod.GET,
        new HttpEntity<>(headers == null ? new HttpHeaders() : headers), String.class);
  }

  private HttpHeaders sign(String path) {
    HttpHeaders headers = new HttpHeaders();
    Signature.buildHttpHeaders("http://" + getHostUrl() + path, PROTECTED_APP_ID, SECRET)
        .forEach(headers::set);
    return headers;
  }

  /**
   * The access key cache is refreshed by a background scan, wait until the new key is visible.
   */
  private void waitUntilAccessKeyIsEnforced() throws InterruptedException {
    for (int i = 0; i < 100; i++) {
      if (!accessKeyServiceWithCache.getAvailableSecrets(PROTECTED_APP_ID).isEmpty()) {
        return;
      }
      TimeUnit.MILLISECONDS.sleep(100);
    }
    throw new IllegalStateException("access key was not loaded into the cache in time");
  }
}
