# 本体运行绑定的兼容升级

## 升级规则

V15 扩展 V14 的保守阻断策略：已有实例也可执行兼容前进升级。项目所有者先查看预检结果，再确认升级。服务端在同一事务中锁项目及活动引用，校验绑定修订号，重新执行结构及全部实例校验，更新对象模型版本/有效发布号/修订号和绑定版本，并写入迁移记录。任意错误全部回滚。

结构规则复用 ObjectTypeCompatibility：已有属性不能删除或改类型，可选不能收紧为必填，新属性必须可选。除显式枚举值映射外，不自动转换类型、不填默认值、不移除属性值、不改变对象 UUID/业务标识。所有旧实例按目标完整定义重新校验。一次最多迁移 10000 个对象；更大规模需要后续批处理任务。

有效发布号表示实例当前采用的模型发布。迁移会增加对象修订号，确保升级前打开的编辑表单不能覆盖新状态。迁移记录保存原对象 ID、类型版本、发布号和修订号；枚举迁移功能加入后，新记录也保存原属性 JSON，不是独立的完整数据备份，也不提供一键回退接口。

## API

在项目运行绑定前缀 `/api/v1/projects/{projectId}/runtime/bindings/{ontologyId}` 下：

- GET `/upgrade-preview?releaseNumber=N`：仅项目所有者；返回源/目标发布、对象数量、绑定修订及兼容结果。预检不写库，最终执行重新校验。
- PUT `/`：沿用 releaseNumber/expectedRevision；原子执行兼容升级与记录。
- GET `/upgrades`：项目成员查看成功升级的版本、时间、对象数。

未发布绑定可显式首次选择版本；相同发布仍沿用修订校验。低于当前发布的绑定请求返回 409。

## 回退与 Palantir 的区别

禁止直接降级是本项目的当前保护策略，不能称为 Palantir 的统一标准。Foundry 官方文档提供对象类型历史恢复和 schema migration revert：

- https://www.palantir.com/docs/foundry/ontology-manager/restore-changes
- https://www.palantir.com/docs/foundry/object-edits/schema-migrations

历史模型定义恢复不等于任意实例数据都能安全降级。未来回退应作为独立受审查迁移，处理新增字段数据、类型转换、关系依赖及升级后编辑；目前不支持直接降低绑定版本。

## 巡查任务演示升级

在“版本演进示例”本体中通过变更集“巡查任务属性扩展”发布对象类型 v4，生成 R5。保留 task_name、notes，新增 task_status（任务状态）、priority（优先级）、scheduled_date（计划日期/DATE）、completed_at（完成时间/TIMESTAMP）、inspector（巡查人员）、location（巡查地点）、inspection_result（巡查结果），均为可选。

独立“对象实例演示”项目从 R4 升级至 R5：7 个实例从类型 v3 升为 v4，对象 ID/业务标识/原属性 JSON 的摘要完全一致，新属性未设置。原关系版本及其固定依赖未修改，其他草稿未发布。

## 枚举约束升级

固定字符串枚举升级支持非法旧值预检、显式映射及原子迁移，详见 [属性枚举与实例值迁移](property-enums.md)。GET 预检现在还返回 enumIssues；compatible 为 false 时必须先解决这些旧值。POST `/upgrade-preview` 可预检携带 enumMappings 的方案；PUT 绑定提交同一映射方案。
