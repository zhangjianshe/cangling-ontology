# 对象类型版本与发布

所有 API 现需账户登录及所属项目权限，写请求携带 CSRF Token，详见 [账户与项目](accounts-and-projects.md)。

## 生命周期与读取语义

创建对象类型同时创建第 1 版草稿（DRAFT），revision 从 1 开始。对象类型 UUID 和 apiName 始终保持不变。每次草稿编辑以及发布成功，revision 增加 1。

发布把当前草稿变为 PUBLISHED，并记录 publishedAt。已发布版本不可编辑、再次发布或删除。要继续演进，必须基于最新已发布版本创建下一版草稿；草稿复制已发布模型内容，revision 重新从 1 开始。同一类型最多一个草稿；目前不提供草稿撤销或删除。

GET 对象类型及列表返回最新已发布版本的内容；若尚无已发布版本，则返回初始草稿内容，保持首次建模的可浏览性。它们是元数据管理接口，不代表草稿可以用于未来的实例写入。初始类型 API 的 createdAt 保持对象类型身份创建时间。版本接口的 createdAt 则是该版本创建时间。

版本历史按 version 降序分页，limit 默认 50、范围 1～100，offset 默认 0、非负。跨 Ontology 读取或修改版本返回 404。

## 接口

下表的 `{type}` 表示 `/api/v1/ontologies/{ontologyId}/object-types/{id}`。所有接口仅在 postgres profile 下启用。

| 方法 | 路径 | 请求 | 成功响应 |
| --- | --- | --- | --- |
| GET | {type}/versions | limit、offset 查询参数 | 200，版本数组 |
| GET | {type}/versions/{version} | 无 | 200，单个版本 |
| POST | {type}/drafts | expectedPublishedVersion | 201，草稿与 Location |
| PUT | {type}/versions/{version} | expectedRevision、displayName、description、properties | 200，修改后的草稿 |
| POST | {type}/versions/{version}/publish | expectedRevision | 200，已发布版本 |

PUT 完整替换模型内容，沿用对象类型属性校验，省略 description 表示清空说明；不能修改 apiName 或对象身份。expectedRevision 和 expectedPublishedVersion 必须为正数，不提供时返回 400。

版本响应包含 objectTypeId、version、status、revision、displayName、description、properties、createdAt、publishedAt。草稿的 publishedAt 为 null。

## 示例

先按 README 创建 Ontology 和对象类型，再将返回的对象类型地址填入 TYPE_URL：

```bash
TYPE_URL=http://localhost:8080/api/v1/ontologies/ONTOLOGY_UUID/object-types/TYPE_UUID

# 初始草稿 revision=1
curl "$TYPE_URL/versions/1"
curl -X POST "$TYPE_URL/versions/1/publish" \
  -H 'Content-Type: application/json' -d '{"expectedRevision":1}'

# 基于已发布的第 1 版创建第 2 版草稿
curl -X POST "$TYPE_URL/drafts" \
  -H 'Content-Type: application/json' -d '{"expectedPublishedVersion":1}'

# 完整替换草稿内容，保留原属性并新增可选说明
curl -X PUT "$TYPE_URL/versions/2" \
  -H 'Content-Type: application/json' \
  -d '{"expectedRevision":1,"displayName":"隐患点","description":"增加说明属性","properties":[{"apiName":"risk_level","displayName":"风险等级","type":"STRING","required":true},{"apiName":"notes","displayName":"说明","type":"STRING","required":false}]}'

# 修改后 revision=2，发布时提交最新修订号
curl -X POST "$TYPE_URL/versions/2/publish" \
  -H 'Content-Type: application/json' -d '{"expectedRevision":2}'
curl "$TYPE_URL/versions?limit=10&offset=0"
```

客户端必须使用服务端返回的修订号；不要固定使用示例中的数字。重复提交已成功执行的发布返回 409，目前不提供幂等请求键。

## 兼容性规则

首次发布没有前一版，允许任何通过基本校验的定义。后续发布与最新已发布版本比较：

| 变化 | 允许 |
| --- | --- |
| 修改类型或属性的显示名称、说明、属性排列顺序 | 是 |
| 新增可选属性 | 是 |
| 必填属性变为可选 | 是 |
| 删除或重命名已有属性 apiName | 否 |
| 修改已有属性的数据类型（包括 INTEGER → LONG） | 否 |
| 新增必填属性 | 否 |
| 可选属性变为必填 | 否 |

不兼容内容可以保存在草稿中，但发布返回 400 / VALIDATION；已发布内容、草稿修订号及状态均不改变。客户端可修复草稿后再次发布。这是保守的结构兼容策略，尚不处理数据回填或类型转换迁移。

名称与参数校验沿用 ProblemDetail 错误格式；过期修订号、非草稿修改、重复发布、已有草稿或基线版本过期返回 409 / CONFLICT；对象或版本不存在返回 404 / NOT_FOUND。

## 持久化与并发

V3 迁移把 V2 已有对象类型无损转换为第 1 版草稿，不自动假定为已发布。稳定对象类型表保留身份和旧列以兼容升级，当前模型内容以版本表为准。旧版 API 和新版本 API 均经版本表读取。

初次创建身份和草稿在同一事务内完成。编辑、发布、创建后继草稿均在事务中锁定所属对象类型行，再检查状态和修订号。发布额外比较校验时的已发布基线版本，防止在兼容性校验与提交之间使用过期基线。唯一索引保证每个类型最多一个草稿，数据库触发器拒绝修改或删除已发布行。

## 验证与范围

JUnit 覆盖兼容性规则；Testcontainers PostgreSQL 测试覆盖完整发布流程、历史不可变、失败后状态保留、过期修订、并发竞争、跨 Ontology 隔离和 V2 数据升级。测试使用独立容器。

当前已接入项目权限和关系类型；发布审批、对象实例和数据迁移执行器仍待实现。

## 工作台版本管理

本体详情的“版本”页签支持完整生命周期：初始草稿编辑和发布、基于最新已发布版本创建下一版草稿、修改草稿名称/说明/属性、查看历史版本定义。存在草稿时不再显示“创建下一版草稿”。OWNER/EDITOR 可修改草稿，VIEWER 只读；发布版本始终只读，接口权限仍由服务端校验。

编辑器每次打开读取指定版本最新内容并保存其 revision；保存提交该修订号，创建后继草稿提交最新已发布 version。冲突或校验失败保留输入及错误提示，不强制覆盖；发生修订冲突时关闭后重新打开以加载最新版本。保存与发布沿用统一加载、防重和成功提示。普通模型视图继续展示最新已发布内容，草稿修改不会提前影响发布模型或既有关系端点。

浏览器使用独立“版本演进示例”验证初始草稿保存、v1 发布、v2 创建、新增必填属性发布被拒绝、改为可选后成功发布、v1 历史定义只读和刷新恢复。原历史模型未改动。
