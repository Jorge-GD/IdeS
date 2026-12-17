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
package com.ctrip.framework.apollo.biz.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ctrip.framework.apollo.biz.MockBeanFactory;
import com.ctrip.framework.apollo.biz.entity.Item;
import org.junit.Before;
import org.junit.Test;

/**
 * {@link ConfigChangeContentBuilder#updateItem(Item, Item)} must not throw a
 * {@link NullPointerException} when the old or the new value is {@code null}, and must only record
 * the change when both values differ.
 */
public class ConfigChangeContentBuilderNullValueTest {

  private ConfigChangeContentBuilder builder;

  @Before
  public void setUp() {
    builder = new ConfigChangeContentBuilder();
  }

  @Test
  public void testUpdateItemOldValueNullNewValueNotNull() {
    Item oldItem = MockBeanFactory.mockItem(1, 1, "timeout", null, 1);
    Item newItem = MockBeanFactory.mockItem(1, 1, "timeout", "100", 1);

    builder.updateItem(oldItem, newItem);

    assertEquals(1, builder.getUpdateItems().size());
    assertNull(builder.getUpdateItems().get(0).oldItem.getValue());
    assertEquals("100", builder.getUpdateItems().get(0).newItem.getValue());
    assertTrue(builder.hasContent());
  }

  @Test
  public void testUpdateItemOldValueNotNullNewValueNull() {
    Item oldItem = MockBeanFactory.mockItem(1, 1, "timeout", "100", 1);
    Item newItem = MockBeanFactory.mockItem(1, 1, "timeout", null, 1);

    builder.updateItem(oldItem, newItem);

    assertEquals(1, builder.getUpdateItems().size());
    assertEquals("100", builder.getUpdateItems().get(0).oldItem.getValue());
    assertNull(builder.getUpdateItems().get(0).newItem.getValue());
    assertTrue(builder.hasContent());
  }

  @Test
  public void testUpdateItemBothValuesNullIsNotRecorded() {
    Item oldItem = MockBeanFactory.mockItem(1, 1, "timeout", null, 1);
    Item newItem = MockBeanFactory.mockItem(1, 1, "timeout", null, 1);

    builder.updateItem(oldItem, newItem);

    assertTrue(builder.getUpdateItems().isEmpty());
    assertFalse(builder.hasContent());
  }

  @Test
  public void testUpdateItemSameValueIsNotRecorded() {
    Item oldItem = MockBeanFactory.mockItem(1, 1, "timeout", "100", 1);
    Item newItem = MockBeanFactory.mockItem(1, 1, "timeout", "100", 1);

    builder.updateItem(oldItem, newItem);

    assertTrue(builder.getUpdateItems().isEmpty());
    assertFalse(builder.hasContent());
  }

  @Test
  public void testUpdateItemDifferentValuesIsRecorded() {
    Item oldItem = MockBeanFactory.mockItem(1, 1, "timeout", "100", 1);
    Item newItem = MockBeanFactory.mockItem(1, 1, "timeout", "1001", 1);

    builder.updateItem(oldItem, newItem);

    assertEquals(1, builder.getUpdateItems().size());
    assertTrue(builder.hasContent());
  }
}
