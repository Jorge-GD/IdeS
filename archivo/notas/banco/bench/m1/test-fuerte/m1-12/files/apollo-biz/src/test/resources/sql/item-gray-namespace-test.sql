--
-- Copyright 2025 Apollo Authors
--
-- Licensed under the Apache License, Version 2.0 (the "License");
-- you may not use this file except in compliance with the License.
-- You may obtain a copy of the License at
--
-- http://www.apache.org/licenses/LICENSE-2.0
--
-- Unless required by applicable law or agreed to in writing, software
-- distributed under the License is distributed on an "AS IS" BASIS,
-- WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
-- See the License for the specific language governing permissions and
-- limitations under the License.
--

-- Gray (branch) cluster/namespace of testApp/default/application (cluster id 1, namespace id 1).
-- The branch cluster name follows the gray cluster naming convention: yyyyMMddHHmmss-<16 alnum>.
-- It must be loaded after namespace-test.sql.
INSERT INTO "Cluster" (`Id`, `Name`, `AppId`, `ParentClusterId`, `IsDeleted`, `DataChange_CreatedBy`, `DataChange_LastModifiedBy`) VALUES (100, '20240101000000-abcdef0123456789', 'testApp', 1, 0, 'default', 'default');

INSERT INTO "Namespace" (`Id`, `AppId`, `ClusterName`, `NamespaceName`, `IsDeleted`, `DataChange_CreatedBy`, `DataChange_LastModifiedBy`) VALUES (101, 'testApp', '20240101000000-abcdef0123456789', 'application', 0, 'apollo', 'apollo');
