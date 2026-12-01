# 苍灵 Ontology

Java 业务对象与行动平台。构想、目标与阶段验收见 [DEV.md](DEV.md)。当前支持 Ontology 创建、对象类型定义校验与持久化，以及草稿编辑、版本发布和兼容性检查。对象实例与行动 API 尚未实现。

## 环境与构建

需要 JDK 21、Maven 3.6.3+；数据库模式另需 Docker Compose 或已有 PostgreSQL 16。

```bash
# 将 JAVA_HOME 指向完整 JDK 21（不能仅安装 JRE）
export JAVA_HOME=/path/to/jdk-21
export PATH="$JAVA_HOME/bin:$PATH"
java -version
javac -version
mvn -B -ntp verify
java -jar ontology-server/target/ontology-server-0.1.0-SNAPSHOT.jar
curl http://localhost:8080/actuator/health
```

默认 local 模式不连接数据库，健康检查返回 UP 仅表示应用已启动。仅用于工程启动验证。IDEA 打开根 pom.xml，项目 SDK 选 Java 21，运行 OntologyApplication。

## PostgreSQL 模式

```bash
cp .env.example .env
# 编辑 .env，设置本地数据库密码；不要提交 .env
set -a
. ./.env
set +a
docker compose up -d --wait
java -jar ontology-server/target/ontology-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=postgres
curl http://localhost:8080/actuator/health
```

Flyway 自动创建 Ontology、对象类型及对象类型版本表，迁移随 ontology-storage JAR 打包。支持 ONTOLOGY_DB_URL、ONTOLOGY_DB_USER、ONTOLOGY_DB_PASSWORD、SERVER_PORT 环境变量。已有数据库用户需要建表权限。

停止本地数据库使用 `docker compose down`，数据保留在命名卷中。应用按 Ctrl+C 停止。

当前未实现业务鉴权，元数据 API 用于本地开发验证。

## 对象类型 API

仅 postgres profile 提供元数据 API；local profile 仍仅用于无数据库启动验证。

| 方法 | 路径 | 结果 |
| --- | --- | --- |
| POST | /api/v1/ontologies | 创建 Ontology，返回 201 |
| POST | /api/v1/ontologies/{ontologyId}/object-types | 创建对象类型，返回 201 和 Location |
| GET | /api/v1/ontologies/{ontologyId}/object-types/{id} | 读取类型 |
| GET | /api/v1/ontologies/{ontologyId}/object-types?limit=50&offset=0 | 按 apiName 排序分页列出 |

```bash
curl -X POST http://localhost:8080/api/v1/ontologies \
  -H 'Content-Type: application/json' \
  -d '{"apiName":"geohazard","displayName":"地灾防治"}'

# 将返回的 id 填入 ONTOLOGY_ID
ONTOLOGY_ID=replace-with-returned-uuid
curl -X POST "http://localhost:8080/api/v1/ontologies/$ONTOLOGY_ID/object-types" \
  -H 'Content-Type: application/json' \
  -d '{"apiName":"hazard_site","displayName":"隐患点","description":"地质灾害隐患点","properties":[{"apiName":"risk_level","displayName":"风险等级","type":"STRING","required":true}]}'
```

apiName 使用小写字母开头的 snake_case（最长 128 字符），displayName 必填且最多 256 字符；description 可选，最多 4000 字符。类型需要 1～256 个属性，每个属性的 apiName 唯一；属性类型支持 STRING、BOOLEAN、INTEGER、LONG、DECIMAL、DATE、TIMESTAMP。required 默认 false，描述未来实例写入时的必填约束；当前不实现实例写入。对象身份使用独立 UUID，不要求定义主键属性。

类型 apiName 在所属 Ontology 内唯一，创建后不可修改。创建时自动生成第 1 版草稿；后续支持编辑草稿、发布以及创建下一版草稿。GET 对象类型优先返回最新已发布内容，首次发布前返回初始草稿。列表 limit 为 1～100，offset 非负。

完整接口、发布示例和兼容性规则见 [对象类型版本与发布](docs/object-type-versioning.md)。

校验失败返回 400，资源不存在返回 404，名称冲突返回 409。错误响应使用 application/problem+json；领域错误额外提供 code（VALIDATION / NOT_FOUND / CONFLICT）。无效 JSON、UUID、未知字段或未知枚举也返回 400。

## 测试

`mvn -B -ntp verify` 包含纯 Java 元数据校验测试、无数据库启动测试和 Testcontainers PostgreSQL 集成测试。Docker 必须可用，首次运行需拉取 postgres:16-alpine 和 Testcontainers 辅助镜像；测试使用独立数据库及动态端口，不连接现有 CIS 数据库。Docker 不可用时集成测试失败，不静默跳过。
