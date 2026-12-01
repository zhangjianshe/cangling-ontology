# 本体变更集、资源版本与发布清单

## 分层与边界

资源身份（UUID/apiName）、资源定义版本、编辑修订号和本体发布号分别管理。ObjectType、LinkType、ActionType 是本体的同级资源；实例数据修改历史不属于模型发布历史。项目引用本体，不改变资源归属。

- 资源版本：已发布定义不可变，草稿的 revision 用于并发校验。
- 变更集：基于某个本体发布号，选择待纳入发布的资源及其精确版本/修订号；保存变更集不影响生产发布。
- 本体发布：一次事务校验并发布选中的草稿，生成完整、不可变的资源清单。未变更资源继承基线。

本阶段实现现有 ObjectType/LinkType 的统一发布编排。对象草稿沿用 V3；关系既有数据注册为 LinkType v1，V9 已补齐关系草稿、编辑和后继版本。ActionType 保留为统一资源种类，但尚无动作定义及执行器，提交动作版本明确拒绝，不伪造可执行动作。动作定义和分支合并是后续工作，不能将当前变更集等同于 Foundry Global Branching。

## 发布流程

1. OWNER/EDITOR 创建变更集，记录当前发布号作为 baseRelease（无发布为 0）。
2. 按资源身份添加精确版本；对象同时记录 expectedRevision。一个变更集中同一资源只能选择一个版本。
3. 发布时锁定本体与变更集，检查变更集 revision、基线发布号、资源归属和资源 revision。
4. 选中的对象草稿执行既有兼容性校验及发布；任意失败则整个事务回滚，其他对象也不会提前发布。
5. 继承基线并覆盖选中资源，生成 R(n+1)；记录发布人、时间、来源变更集，封存变更集。

已发布资源不能降级到早于基线的版本。发布冲突返回 409，用户须创建新变更集重新选择；不会自动 rebase 或静默覆盖。空变更集不能发布。不提供资源删除和回滚入口。

## 关系依赖

关系 v1 继续固定原有 sourceVersion/targetVersion，发布新对象版本不会自动重定向关系。发布清单区分当前选择 resources 与精确依赖 dependencies：例如对象主版本 v2 与关系依赖的对象 v1 可以同时存在于快照中。所有依赖必须属于同一本体且已发布；依赖定义也封存在不可变资源版本库中。关系演进须显式选择新端点版本，基数放宽允许发布；基数收紧仍需后续实例迁移校验。

## API

前缀 `/api/v1/ontologies/{ontologyId}`，沿用会话、CSRF、OWNER/EDITOR 写权限与 VIEWER 读取权限。

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | /releases | 分页读取发布历史 |
| GET | /releases/{number} | 完整清单及依赖快照 |
| GET | /change-sets | 分页读取变更集 |
| POST | /change-sets | 创建变更集，title、expectedBaseRelease |
| GET | /change-sets/{id} | 读取变更集及所选资源 |
| PUT | /change-sets/{id}/resources | 添加/替换选择，kind、resourceId、version、expectedResourceRevision、expectedRevision |
| DELETE | /change-sets/{id}/resources/{kind}/{resourceId} | 移除选择，expectedRevision 查询参数 |
| POST | /change-sets/{id}/publish | expectedRevision，原子发布并封存 |

旧对象单独发布及关系创建 API 作为兼容入口，自动生成单资源变更集与本体发布；对象 GET 读取行为不变。新界面以本体“版本”展示本体发布及变更集，对象类型历史移至“对象类型”的所选对象详情操作。

## 数据迁移与验收

V8 新增统一资源快照、变更集及发布表。已发布对象版本和全部关系 v1 无损注册；每个已有已发布资源的本体生成 R1“历史基线”，包含最新已发布对象与现有关系及依赖。旧草稿不自动发布。保留所有原 UUID、版本号、修订号、关系端点和权限，不修改 V1–V7。

数据库保护已发布快照及清单不被改写。测试覆盖旧数据基线、草稿不被隐式发布、跨本体隔离、只读拒绝、CSRF、过期变更集/基线/资源修订冲突、依赖固定、原子失败回滚和兼容 API。界面验证变更集选择、发布、清单及对象历史。

## V9 关系版本补充

关系草稿与任意已发布版本均可选择；发布顺序显式为 OBJECT_TYPE → LINK_TYPE，同一事务可发布对象草稿及其关系依赖。旧关系 v1、旧快照和清单不变。关系创建旧接口保持直接发布，新的 /link-types/drafts 入口用于草稿。详见 [关系版本设计](link-types.md)。
