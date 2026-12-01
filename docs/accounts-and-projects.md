> 更新：本体已从项目中独立，以下涉及项目内本体与继承编辑权的旧描述由 [本体与项目设计](ontology-ownership.md) 取代。项目自身的归属与成员规则继续有效。

# 账户与项目

## 用户流程

在 PostgreSQL 模式下访问 `/account.html#register` 注册邮箱、姓名和密码。密码至少 12 个字符，最多 72 个 UTF-8 字节。邮箱去除首尾空格并统一为小写，唯一约束防止重复注册。密码以 BCrypt（cost 12）哈希保存，接口不会返回密码或哈希。

注册页注册成功后执行登录，进入 `/workspace.html`。先选择个人或团队空间创建项目，再在项目内创建 Ontology。每个 Ontology 只属于一个项目；apiName 在项目内唯一，不同项目可以使用相同名称。对象类型、版本和关系均继承所属 Ontology 的项目访问边界。

工作台提供项目切换、项目内 Ontology 切换、成员列表及添加已注册成员。刷新保留当前项目和有效的 Ontology 选择。页面不把登录凭证存入 localStorage。

## 权限

| 角色 | 查看模型与历史 | 创建/编辑/发布模型 | 添加成员 |
| --- | --- | --- | --- |
| OWNER | 是 | 是 | 是 |
| EDITOR | 是 | 是 | 否 |
| VIEWER | 是 | 否 | 否 |

个人项目归创建者所有，团队项目归独立团队所有。团队管理员可管理其项目；团队成员按基础权限继承访问，也可获得单独授权。现已提供成员及直接授权管理、项目设置与个人/团队归属转移，详细规则见 [个人、团队与项目归属](team-projects.md)。项目删除与团队删除仍未实现。

未登录 API 读取返回 401，未登录访问工作台跳转账户页。无项目成员资格的资源返回 404，避免泄露项目或模型是否存在；只读成员执行写入返回 403。列表只返回当前账户能访问的数据。旧的 `/api/v1/ontologies/{id}/...` 所有对象、版本和关系路由也执行项目校验，不能通过已有 UUID 绕过项目边界。该鉴权边界用于 HTTP API；内部 Java 服务和数据库管理操作属于可信进程。

## 会话与 CSRF

使用服务端 Session 和 HttpOnly、SameSite=Lax Cookie，会话闲置 30 分钟过期。登录时更换 Session ID，退出时注销会话并清除 Cookie。服务重启后需要重新登录；当前未引入共享 Session 存储。

所有写请求，包括注册、登录、退出，均需要 CSRF Token。先请求 `GET /api/v1/auth/csrf`，保留返回的 Session Cookie，然后用响应中的 headerName 和 token 设置请求头。登录后刷新 Token，退出后重新开始会话。浏览器通过同源请求自动携带 Cookie，公共 helper 负责 Token 管理。服务端不启用跨源 CORS。

登录请求为 `application/x-www-form-urlencoded` 的 email/password，其余 JSON 写接口使用 `application/json`。

| 方法 | 路径 | 功能 |
| --- | --- | --- |
| GET | /api/v1/auth/csrf | 取得 CSRF 头名及 Token |
| POST | /api/v1/auth/register | 注册 email/displayName/password，201；不会自动建立服务端登录会话 |
| POST | /api/v1/auth/login | 登录，200；错误凭证统一 401 |
| GET | /api/v1/auth/me | 当前账户 |
| POST | /api/v1/auth/logout | 退出，204 |
| GET / POST | /api/v1/projects | 列出自己的项目 / 创建 name、description |
| GET / POST | /api/v1/projects/{projectId}/members | 查看成员 / 添加 email、role |
| GET / POST | /api/v1/projects/{projectId}/ontologies | 列出 / 创建 apiName、displayName |

项目和 Ontology 列表均支持 limit（1～100、默认 50）与非负 offset。全局 `GET /api/v1/ontologies` 现在只返回当前账户可访问的数据，可传 projectId 筛选；`POST /api/v1/ontologies` 为兼容入口，但必须在 JSON 中指定 projectId。

部署 HTTPS 时设置 `ONTOLOGY_COOKIE_SECURE=true`。本地预览使用回环 HTTP，因此默认 false。当前未实现邮箱验证、找回密码、登录限速和多因素认证；公开生产部署前需要补齐相应账户防护。页面自填邮箱并不代表已经验证了邮箱所有权。

## 启动管理员与存量数据

PostgreSQL 模式启动时，自动检查 `admin@cangling.cn`。不存在时创建该账户，显示名称为“管理员”，密码从 `ONTOLOGY_BOOTSTRAP_ADMIN_PASSWORD` 读取；已存在时保留原账户、名称和密码，不因环境变量改变而重置。公开注册保留该邮箱，不能抢占初始化账户。管理员是普通项目账户，通过项目 OWNER 权限管理模型，不会自动取得其他人的项目。

普通注册要求至少 12 个字符。按用户明确要求，启动管理员允许显式配置至少 8 个字符、最多 72 个 UTF-8 字节的初始密码。首次创建缺少有效初始化密码时启动失败，并提示设置环境变量；不会回退到公开默认密码。已存在管理员时不要求再次提供密码。

本机指定的初始化密码存放于 `~/.config/cangling-ontology/dev.env`，权限 0600，不属于仓库，也不会在日志或文档中显示。启动可执行：

```bash
./tools/run-local.sh
```

脚本读取该私有环境文件（可用 ONTOLOGY_ENV_FILE 指定其他路径），启动 4174 回环端口的 PostgreSQL 模式服务。新环境需设置 JAVA_HOME、数据库连接变量及首次管理员密码；`.env.example` 仅包含占位符。

V5 为旧 Ontology 加入项目外键，模型及全部对象类型、版本和关系都保留在 ID 为 `00000000-0000-0000-0000-000000000001` 的 Historical models 项目中。启动初始化把尚无其他所有者的历史项目归属给 admin@cangling.cn，不授予新注册用户访问权。若已由管理员指定给其他所有者，不覆盖原归属。

保留 `tools/assign-legacy-owner.sh registered-email` 作为明确的本机管理员维护操作。默认目标为 cangling-ontology-dev 容器；可用 ONTOLOGY_DB_CONTAINER、ONTOLOGY_DB_USER、ONTOLOGY_DB_NAME 指定其他管理目标。它要求本地 Docker 权限，不是公开 API。账户不存在时不写入，不覆盖其他已有所有者，对同一目标重复执行保持幂等。

## 验证

39 项测试全部通过：15 项领域单元测试、14 项带真实登录及 CSRF 的模型 PostgreSQL 集成测试、8 项账户/权限/启动管理员集成测试、2 项启动/静态资源测试。覆盖密码哈希、大小写归一化、重复注册、非法密码、真实 Session 登录与 ID 轮换、登录后旧 CSRF 拒绝、退出失效、匿名拒绝、项目列表过滤、直接 URL 越权拒绝、只读写入拒绝、成员管理角色限制及无主历史项目隔离。

开发浏览器使用独立测试账户验证注册自动登录、创建项目及项目内 Ontology；随后按用户指示验证了系统初始化管理员登录和历史模型访问。测试账户不拥有 Historical models。新增测试确认首次创建、显式 8 位初始化密码、重复启动不重置密码以及公共注册不能抢占保留邮箱。

参考：[Spring Security 会话管理](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/session-management.html)、[CSRF 官方说明](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)。
