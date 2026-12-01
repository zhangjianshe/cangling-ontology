# 关系类型、草稿与版本管理

## 身份、版本与读取

关系稳定 UUID/apiName 与定义版本分离，允许同一本体内的有向关系和自关联。定义版本包含名称、说明、源/目标对象类型及精确对象版本、基数。revision 是草稿编辑并发号；version 是资源定义版本；本体 Rn 是完整发布清单，三者不能混用。

普通 GET/列表优先返回最新已发布版本，首次发布前返回初始草稿，并增加 version/status/revision 字段；原有字段和创建时间保持兼容。工作台同时显示已发布关系和初始关系草稿；草稿使用带“草稿”标记的虚线预览，不视为已发布。

一个关系最多一个草稿。后继草稿复制最新已发布定义，version+1，revision 从 1 开始。每次编辑和发布递增 revision；发布后定义不可修改或删除。编辑错误、并发冲突、发布校验失败均保留已保存草稿及原发布内容。

## 端点与基数

端点必须存在且属于同一本体。关系草稿允许引用对象草稿版本，发布时两端必须已发布。统一变更集按对象、关系的依赖顺序发布，支持同一事务发布对象草稿及引用它们的关系草稿；缺失依赖、不兼容关系等任一失败会回滚整个事务。

| 基数（源→目标） | 一个源可关联目标数量 | 一个目标可关联源数量 |
|---|---|---|
| ONE_TO_ONE | 最多一个 | 最多一个 |
| ONE_TO_MANY | 多个 | 最多一个 |
| MANY_TO_ONE | 最多一个 | 多个 |
| MANY_TO_MANY | 多个 | 多个 |

不规定最小参与数，当前无关系实例执行器。

后继发布采用保守兼容策略：允许名称/说明修改、端点对象版本前进和基数放宽；拒绝更换源/目标类型、方向反转、端点版本回退及基数收紧。ONE_TO_ONE 可放宽为其他三种；ONE_TO_MANY/MANY_TO_ONE 仅能保持或放宽为 MANY_TO_MANY；MANY_TO_MANY 不可收紧。草稿可保存不兼容内容，发布时才拒绝。将来如需收紧，应先实现关系实例检查及迁移，不在此处静默改变约束。

## REST API

前缀 `/api/v1/ontologies/{ontologyId}/link-types`，postgres profile，同源会话与 CSRF。OWNER/EDITOR 可创建、编辑、发布，VIEWER 可读取。服务端检查跨本体访问；项目引用仅提供读取权限。

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | / | 兼容旧入口：直接创建并统一发布 v1 |
| POST | /drafts | 创建关系及初始草稿 |
| GET | / | 列出当前关系定义 |
| GET | /{id} | 读取当前定义 |
| GET | /{id}/versions | 版本倒序分页 |
| GET | /{id}/versions/{version} | 读取指定版本 |
| POST | /{id}/drafts | expectedPublishedVersion，复制最新发布定义 |
| PUT | /{id}/versions/{version} | expectedRevision，完整替换草稿内容 |
| POST | /{id}/versions/{version}/publish | expectedRevision，创建单资源变更集及本体发布 |

创建请求沿用 apiName、displayName、description、sourceObjectTypeId、sourceVersion、targetObjectTypeId、targetVersion、cardinality。编辑请求不接受 apiName/身份字段，完整替换名称、说明、端点与基数。版本响应包含 linkTypeId/version/status/revision、定义内容、createdAt/publishedAt。

分页 limit 默认 50、范围 1～100，offset 非负。非法字段/枚举/版本或不兼容发布返回 400；资源不存在或跨本体返回 404；重名、已有草稿、过期修订/发布基线、编辑已发布内容返回 409。错误沿用 ProblemDetail。

## 统一发布

LINK_TYPE 的任意草稿或已发布版本均可纳入变更集，选择精确 version 与 expectedResourceRevision。本体发布清单替换该关系的当前选择并继承其他资源；dependencies 从所选关系版本的精确端点计算，不自动重定向到最新对象版本。旧版本、旧清单及既有快照不可改写，复用资源版本时使用已封存的快照。

详见 [本体发布设计](ontology-releases.md)。

## 存储与迁移

V9 新增 ontology_link_type_version，保留原 ontology_link_type 行作为稳定身份与初始历史内容，普通 API 从版本表读取。旧关系逐条无损迁为 PUBLISHED v1/revision=1，createdAt/publishedAt 采用旧创建时间；原 UUID/apiName、端点、基数、对象版本、资源快照和发布清单不变。V1～V8 不修改。

组合外键保证同一本体和精确端点存在；触发器拒绝改写已发布版本，发布状态下要求端点已发布；唯一索引和关系行锁保证单草稿及并发编辑安全。发布事务使用本体锁并先对象后关系，避免依赖未发布或部分提交。

## 工作台与验收

关系页支持创建草稿、查看当前定义及关系版本、编辑草稿、创建后继草稿、查看历史只读定义和单资源发布；本体版本页可选择各关系的草稿或已发布版本纳入统一变更集。API 名称在编辑中只读，默认选择已发布对象端点，也允许显式选择草稿端点以进行批量发布。

测试覆盖四种基数的全部转换、端点身份与版本演进、草稿生命周期、历史不可变、修订冲突、并发草稿创建/编辑、权限/CSRF/跨本体拒绝、混合发布依赖顺序、失败回滚及 V8→V9 无损升级。开发库升级前备份，升级前后旧关系、对象版本、资源快照和发布清单摘要相同。浏览器使用独立示例验证 v1→v2、不兼容发布拒绝及修复、统一清单、历史只读及刷新恢复。
