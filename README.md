# 苍灵 Ontology

Java 业务对象与行动平台。构想、目标与阶段验收见 [DEV.md](DEV.md)。当前支持邮箱注册、会话登录、项目和成员管理，以及个人/团队独立拥有的 Ontology、项目引用、对象类型、版本发布和关系定义。对象实例与行动 API 尚未实现。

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

元数据 API 需要登录并具有本体读取或编辑权限；项目引用仅提供读取权限。账户功能仅在 PostgreSQL 模式下可用。

## 账户、项目与模型

使用 PostgreSQL 模式启动后，访问 `/account.html#register` 注册并登录，在 `/workspace.html` 独立创建个人/团队本体与项目，再由项目引用本体。项目创建者为所有者，可添加已注册账户为编辑者或只读成员。

- [账户、项目、权限与 API](docs/accounts-and-projects.md)
- [对象类型版本与发布](docs/object-type-versioning.md)
- [关系类型与工作台](docs/link-types.md)

所有写 API 需要 CSRF Token；先访问 `/api/v1/auth/csrf`，保留 Cookie 并在写请求中携带返回的 Token。登录后重新获取 Token。公共注册和登录接口也受 CSRF 保护。

启动时自动初始化 `admin@cangling.cn`（管理员），仅在账户不存在时使用 `ONTOLOGY_BOOTSTRAP_ADMIN_PASSWORD` 创建，已有密码不重置。存量模型保留原归属并由原项目继续引用。初始化密码不写入仓库；本机已配置私有环境文件，可用 `./tools/run-local.sh` 启动。

## 测试

`mvn -B -ntp verify` 包含纯 Java 元数据校验测试、无数据库启动测试和 Testcontainers PostgreSQL 集成测试。Docker 必须可用，首次运行需拉取 postgres:16-alpine 和 Testcontainers 辅助镜像；测试使用独立数据库及动态端口，不连接现有 CIS 数据库。Docker 不可用时集成测试失败，不静默跳过。

## 产品首页

服务启动后访问 `/`，可查看响应式产品首页，体验浏览器内的示例模型、版本发布演示和 API 示例。页面在 local 与 postgres 模式下均可用，无额外前端构建步骤。演示不会修改服务器数据；关系能力仍属于规划内容。前端结构和验证说明见 [Landing page](docs/landing-page.md)。

## 模型工作台与关系

PostgreSQL 模式下访问 `/workspace.html`，可管理真实 Ontology、创建并发布对象类型，以及创建绑定已发布端点的有向关系。支持四种基数及关系读取。纯静态预览不提供这些 API。详见 [关系类型与工作台](docs/link-types.md)。

## 系统语言

首页、账户页和工作台均支持右上角切换 **中文 / English**，默认中文，并在当前浏览器中记住选择。用户自定义的模型内容与 API 标识不自动翻译。实现及验证见 [系统语言](docs/language-settings.md)。

## 个人和团队项目

项目现在明确归属于个人账户或团队，支持团队成员管理、默认权限继承、项目直接授权和归属转移。工作台侧栏可切换个人空间、团队空间及协作项目。详见 [个人、团队与项目归属](docs/team-projects.md)。

## 本体与项目独立归属

个人、团队分别拥有本体和项目，项目通过授权引用本体，引用不授予本体编辑权。关系、迁移、API 与界面见 [本体与项目设计](docs/ontology-ownership.md)。

## 本体与项目页面

访问 `/ontologies` 管理本体，访问 `/projects` 管理项目。资源详情拥有独立 URL；项目详情可引用已有本体。页面支持直接访问、登录返回、刷新与浏览器前进后退。详见 [页面与导航设计](docs/page-navigation.md)。原 `/workspace.html` 入口继续兼容。

### 本体统一发布

本体版本页通过变更集发布完整资源清单；旧对象版本、关系端点和接口保持兼容。数据结构、API、迁移策略及当前范围见 [本体发布设计](docs/ontology-releases.md)。

关系类型已支持草稿编辑、后继版本和统一变更集发布；旧关系数据保留为已发布 v1。接口和兼容性规则见 [关系版本设计](docs/link-types.md)。
