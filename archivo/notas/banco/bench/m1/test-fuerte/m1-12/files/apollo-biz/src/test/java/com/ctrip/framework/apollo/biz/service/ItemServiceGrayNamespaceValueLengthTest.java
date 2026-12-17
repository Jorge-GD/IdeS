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
package com.ctrip.framework.apollo.biz.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.when;

import com.ctrip.framework.apollo.biz.AbstractIntegrationTest;
import com.ctrip.framework.apollo.biz.config.BizConfig;
import com.ctrip.framework.apollo.biz.entity.Item;
import com.ctrip.framework.apollo.biz.repository.ItemRepository;
import com.ctrip.framework.apollo.common.exception.BadRequestException;
import java.util.Collections;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;

/**
 * Verifies that the item value length limit applied when saving an item into a gray (branch)
 * namespace is the one of its parent namespace.
 */
public class ItemServiceGrayNamespaceValueLengthTest extends AbstractIntegrationTest {

  private static final long PARENT_NAMESPACE_ID = 1L;
  private static final long GRAY_NAMESPACE_ID = 101L;

  private static final int DEFAULT_LIMIT = 5;
  private static final int PARENT_NAMESPACE_LIMIT = 20;

  @Autowired
  private ItemRepository itemRepository;
  @Autowired
  private NamespaceService namespaceService;
  @Autowired
  private AuditService auditService;

  @Mock
  private BizConfig bizConfig;

  private ItemService itemService;
  private AutoCloseable mocks;

  @Before
  public void setUp() {
    mocks = MockitoAnnotations.openMocks(this);
    itemService = new ItemService(itemRepository, namespaceService, auditService, bizConfig);

    when(bizConfig.itemKeyLengthLimit()).thenReturn(100);
    // global default limit: applies to every namespace without a more specific override
    when(bizConfig.itemValueLengthLimit()).thenReturn(DEFAULT_LIMIT);
    // only the parent namespace has a raised limit; the gray namespace has its own (new) id,
    // so it has no namespace-level override
    when(bizConfig.namespaceValueLengthLimitOverride())
        .thenReturn(Collections.singletonMap(PARENT_NAMESPACE_ID, PARENT_NAMESPACE_LIMIT));
  }

  @After
  public void tearDown() throws Exception {
    if (mocks != null) {
      mocks.close();
    }
  }

  @Test
  @Sql(scripts = {"/sql/namespace-test.sql", "/sql/item-test.sql",
      "/sql/item-gray-namespace-test.sql"},
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/sql/clean.sql", executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void testSaveItemInGrayNamespaceUsesParentNamespaceValueLengthLimit() {
    // longer than the default limit, but within the parent namespace limit
    String value = repeat('v', DEFAULT_LIMIT + 5);

    Item saved = itemService.save(createItem(GRAY_NAMESPACE_ID, "k3", value));

    assertNotNull(itemRepository.findById(saved.getId()).orElse(null));
    assertEquals(value, saved.getValue());
  }

  @Test
  @Sql(scripts = {"/sql/namespace-test.sql", "/sql/item-test.sql",
      "/sql/item-gray-namespace-test.sql"},
      executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
  @Sql(scripts = "/sql/clean.sql", executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
  public void testSaveItemInGrayNamespaceRejectsValueLongerThanParentNamespaceLimit() {
    String value = repeat('v', PARENT_NAMESPACE_LIMIT + 1);

    BadRequestException e = assertThrows(BadRequestException.class,
        () -> itemService.save(createItem(GRAY_NAMESPACE_ID, "k3", value)));

    assertTrue(e.getMessage(), e.getMessage().contains("value too long"));
    assertTrue(e.getMessage(), e.getMessage().contains("length limit:" + PARENT_NAMESPACE_LIMIT));
  }

  private static String repeat(char c, int times) {
    StringBuilder sb = new StringBuilder(times);
    for (int i = 0; i < times; i++) {
      sb.append(c);
    }
    return sb.toString();
  }

  private Item createItem(long namespaceId, String key, String value) {
    Item item = new Item();
    item.setNamespaceId(namespaceId);
    item.setKey(key);
    item.setValue(value);
    item.setType(0);
    item.setComment("");
    item.setLineNum(3);
    return item;
  }

}
