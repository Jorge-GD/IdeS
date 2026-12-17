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
INSERT INTO "App" (AppId, Name, OwnerName, OwnerEmail) VALUES ('accessKeyProtectedApp','accessKeyProtectedApp','someOwnerName','someOwnerName@ctrip.com');

INSERT INTO "Cluster" (AppId, Name) VALUES ('accessKeyProtectedApp', 'default');

INSERT INTO "AppNamespace" (AppId, Name, IsPublic) VALUES ('accessKeyProtectedApp', 'application', false);

INSERT INTO "Namespace" (AppId, ClusterName, NamespaceName) VALUES ('accessKeyProtectedApp', 'default', 'application');

INSERT INTO "Release" (Id, ReleaseKey, Name, Comment, AppId, ClusterName, NamespaceName, Configurations)
  VALUES (9701, 'TEST-ACCESS-KEY-RELEASE', 'INTEGRATION-TEST-ACCESS-KEY','First Release','accessKeyProtectedApp', 'default', 'application', '{"protectedKey":"protectedValue"}');
