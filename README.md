# ai-memory

`ai-memory` 是 Kellen AI 体系的独立记忆服务，负责统一管理短期记忆、长期记忆、候选记忆写入、召回、删除、归档、脱敏、授权和审计边界。

个人公共包是 `com:utils`（版本以 `build.gradle` 为准），跨服务契约固定为 `com:rpc-api:2.0.0`。个人与公司共用私有 Maven 地址，utils 分别使用 `com` 与 `com.kellen` group 隔离；Java 包名保持 `com.kellen.*`。

当前仓库从现有 Java 微服务骨架复制初始化，已保留 Spring Boot、Nacos、Dubbo、MyBatis-Plus、Gradle、CI、脚本和完整 AI 编程规范。当前版本已提供短期记忆、长期候选写入、召回、治理、Qdrant 派生索引任务和 Dubbo/HTTP 调用入口。

代码分支只保留 `main`（正式主干）与短功能分支。分支不自动改变运行 profile；完整功能进入远端 main 并核对后，按本任务授权清理本地与远程功能分支，保护未合、其他 worktree 占用及长期分支。细则见 [分支管理规范](docs/ai-coding/BRANCHING_SPEC.md)。

## 启动入口

主应用类为 `com.kellen.AiMemoryApplication`，IDE 可直接运行该类。Gradle `bootRun` 与可执行 JAR 的入口由 `springBoot.mainClass` 统一指定；仍使用 `./gradlew bootRun` 或 `java -jar build/libs/ai-memory.jar`，工作目录保持为当前服务仓库根目录。

## 本地启动

缺省 profile 是 `prod`，直接启动就行：`application-prod.yml` 里写着连 Nacos 的地址、命名空间、账号与口令缺省值，连的是现在唯一的一套环境 `github-dev`。IDE 的 working directory、`./gradlew bootRun` 和 `java -jar build/libs/ai-memory.jar` 的当前目录都用本仓库根目录。

要连别处时用进程环境变量 `GITHUB_NACOS_SERVER_ADDR`、`GITHUB_NACOS_NAMESPACE`、`GITHUB_NACOS_GROUP`、`GITHUB_NACOS_USERNAME`、`GITHUB_NACOS_PASSWORD` 覆盖缺省值，本机、服务器、容器与 Kubernetes 都一样，不再建私有的 `config/application-*.yml`。变量设成空串不算没提供，不报错、也不用缺省值，Nacos 客户端把空地址回落到 `127.0.0.1:8848`、把空命名空间当成 public，所以不要留空的键。控制台使用 `18080`，客户端/SDK 使用 `8848`，SDK gRPC 连接使用 `9848`，不能把控制台端口当客户端地址。

灰度实例用 `APP_ENV=prod,canary` 启动：注册名变成 `ai-memory-canary-<标签>`，没带有效灰度凭据的请求一律拒绝。谁走灰度由 Nacos `canary.yaml` 的名单与比例决定，怎么开关、代码要守什么见 utils 的 `docs/ai-coding/CANARY_SPEC.md`。

除了引导配置里这一组 Nacos 连接（本仓库公开，靠这台 Nacos 只在内网可达），别的凭据只放在部署方的私有输入里（本机私有文件、目标机的环境文件或集群 Secret）。完整约定见 `docs/ai-coding/ENVIRONMENT_CONFIG_SPEC.md`。

## 服务边界

`ai-memory` 负责：

- 短期记忆：会话摘要、最近原文窗口、裁剪和清理策略。
- 长期记忆：患者级事实、问卷结果、重要健康线索、用户偏好。
- 写入策略：只接受受控来源或候选记忆，做幂等、置信度、敏感字段和授权校验后入库。
- 召回策略：按患者、来源租户、会话、用途和权限返回可注入模型的少量上下文。
- 治理能力：删除、归档、脱敏、撤销、重建索引、审计。
- 存储分层：PostgreSQL 是权威库，Redis 是缓存/锁，Qdrant 是长期记忆的派生语义索引。

`ai-memory` 不负责：

- 客户端登录、患者选择、对话列表和 UI 展示历史，这些属于 `ai`。
- 问卷流程状态机、当前题推进和答案主表，这些属于 `ai`。
- 模型推理、Prompt 组织和结构化输出，这些属于 `ai-agent`。
- 公共知识库、医学指南、FAQ、文档切片检索，这些属于 `rag`。

## 与其它服务关系

```text
client apps
  -> ai
       -> ai-memory
       -> ai-agent

ai-agent
  -> ai-memory
  -> rag

rag
  -> Qdrant for public knowledge indexes

ai-memory
  -> PostgreSQL authoritative memory
  -> Redis cache/locks
  -> Qdrant derived long-memory semantic index
```

## 存储原则

- PostgreSQL 保存所有权威记忆、候选写入、来源、授权范围和审计字段。
- 短记忆不使用 Qdrant；短记忆需要严格时序，使用会话窗口 + 滚动摘要。
- 长记忆可以使用 Qdrant 做语义召回，但 Qdrant 只保存可重建索引，不保存唯一事实。
- Redis 不做权威库，只做热点读取缓存、幂等锁、异步索引锁和短 TTL 控制。

## 当前接口

```text
GET /api/ai-memory/capabilities
POST /api/ai-memory/short-messages
POST /api/ai-memory/short-summaries
POST /api/ai-memory/candidates
POST /api/ai-memory/retrievals
POST /api/ai-memory/governance
POST /api/ai-memory/vector-rebuild-tasks
```

HTTP 接口用于联调和管理后台，服务间调用优先使用 `rpc-api` 中的 Dubbo 契约：

- `MemoryShortMemoryRpcService`
- `MemoryCandidateRpcService`
- `MemoryRetrievalRpcService`
- `MemoryGovernanceRpcService`

## Nacos 配置

`application-prod.yml` 只保存连接 Nacos 的启动入口、`spring.config.import` 列表与灰度实例的差别。当前 `ai-memory` 加载：

```text
logging.yml
reuse-configuration.yaml
traffic-governance.yaml
actuator.yaml
security-auth.yaml
swagger.yaml
ai-memory-spring.yaml
mybatis-plus.yaml
redis.yaml
seata.yaml
dubbo.yaml
canary.yaml
```

`1.1.3` 移除三个 profile 对 `ai-model-secrets.yaml` 的导入。记忆服务不执行模型推理，其运行依赖也没有 Google/Spring AI 模型自动配置，不需要加载 Google 凭据或模型名；服务配置、Qdrant 与其它导入的顺序和值保持。已经运行的进程须受控重启新制品后再核对，源码变更不表示旧进程已卸载凭据。真实密钥、数据库密码及 Qdrant 密钥只放 Nacos 或环境变量，不进入仓库。

## DDL

PostgreSQL 数据源用 dynamic-datasource 原生配置：`application.yml` 的 `spring.datasource.dynamic` 块放连接池与 Seata 参数，Nacos 的 `spring.datasource.dynamic.datasource.master/gray` 放地址与账号，驱动为 `org.postgresql.Driver`；JDBC URL 不带 `connectTimeout`、`socketTimeout`。字符字段使用 ICU `fleet_general_ci` 保留常用大小写、重音不敏感的等值、唯一键和 `LIKE` 查询；这不等于完整复刻 MySQL Unicode 权重或尾空格规则，迁移前必须检查唯一键碰撞和尾空格。PG 18 的 nondeterministic collation 支持 `LIKE`，不要将现有查询改成不支持该排序规则的 `ILIKE` 或正则匹配。

真实 PG 结构回归（`PostgresqlSchemaIT`）是 `src/integrationTest` 里以 `IT` 结尾的容器测试：CI 用 Testcontainers 起临时 PostgreSQL 18 实际执行，每个测试独占随机 schema；本机没有 Docker 时整类跳过。H2 回归不能代替 PostgreSQL 验收。

表结构只由本服务的 Flyway 迁移维护：

```text
src/main/resources/db/migration/V1__baseline.sql             现有结构快照，只在空库执行
src/main/resources/db/migration/V2__drop_ddl_history.sql     删除旧 DDL 方式的执行记录表
src/main/resources/db/migration/V3__rename_audit_columns.sql 审计列按实体基类改名
src/main/resources/db/migration/V4__add_create_dept.sql      租户表新增创建部门列 create_dept
src/main/resources/db/migration/V5__rename_create_by_update_by.sql 审计列 creator/updater 改为 create_by/update_by
src/main/resources/db/migration/V6__rename_sorting_to_sort.sql     排序列 sorting 改名 sort（7 张表）
```

迁移后的表：

- `ai_memory_short_summary`：短期会话摘要。
- `ai_memory_short_message`：短期原文窗口。
- `ai_memory_long_fact`：长期患者事实权威表。
- `ai_memory_candidate`：候选记忆写入表。
- `ai_memory_event`：删除、归档、脱敏、召回审计事件。
- `ai_memory_vector_task`：Qdrant 索引同步任务。
- `ai_memory_retrieval_eval`：召回评估记录。

表结构只由本服务 `src/main/resources/db/migration` 的 Flyway 迁移管理；已提交的迁移文件不修改，改结构只新增 `V<下一个>__<说明>.sql`；新库保持空库，由服务首次启动时的 Flyway 建表，不手工执行任何公共脚本。已有的库由 `baseline-on-migrate` 把版本 1 登记为基线、不执行 V1，再执行 V2 起的迁移。Seata AT 的 `undo_log` 在 `V1__baseline.sql` 里；数据源块固定 `spring.datasource.dynamic.seata: true`，新空库由 utils 在建池之前先执行 Flyway 建出该表。

排序列改名（第6阶段第三部分，1.3.5）：`V6__rename_sorting_to_sort.sql` 把 7 张表的 `sorting` 改名 `sort`，对应 utils 2.0.9 的 `EntityBase.sort`。Flyway 社区版没有撤销迁移，这次也没有改名前的备份（迁移在服务启动时先执行了），所以回退不靠还原备份，而是反向改名：停掉依赖 utils 2.0.9 的服务；确认 `undo_log` 为空（Seata AT 的回滚镜像记的是列名）；在一个事务里把这 7 张表的 `sort` 改回 `sorting`，并删掉 `flyway_schema_history` 里 V6 这一条（不删的话旧服务照样能启动，但以后重新升级时 V6 不会再跑，新代码就找不到 `sort` 列）；本服务换回 1.3.4、utils 换回 2.0.8，admin-web 同时退回 1.2.3。逐库回退脚本与手册由维护者保存在本机备份目录，不进本仓库。

## 验证命令

```bash
./gradlew clean compileJava -x test
./gradlew test
bash scripts/check-secrets.sh
```

如果依赖 `utils` 或 `rpc-api` 有调整，先在同级项目执行 `./gradlew publishToMavenLocal`，再回到本项目编译。

通用安全、隔离与本批验证边界见 [安全与架构说明](docs/security-architecture-sync.md)。

## 服务镜像

`ci.yml` 的 `Service Image` 任务调用 utils 的可复用工作流 `service-image.yml`，把这个仓库构建成镜像，并核对镜像配置、证书能不能并入信任库、应用取不到 Nacos 配置时会不会明确失败。推送到 `main` 才发布到 GHCR（`linux/amd64` 与 `linux/arm64`，带物料清单与签名的来源证明），拉取请求和手动触发不发布。标签、按摘要引用和核对签名的办法见 utils 的 `ops/image/README.md`。

同一个镜像可以部署到任意环境，也能当灰度实例跑（部署时给 `APP_ENV=prod,canary`）。引导配置随 jar 进了镜像，所以镜像里带着连 Nacos 的缺省值，其中有应用账号的口令。部署不靠这些缺省值，`APP_ENV`、`GITHUB_NACOS_*` 等变量都在部署时给：服务器上用 utils 的 `ops/compose/services`，Kubernetes 用 utils 的 `ops/k8s/fleet`。

根目录原来的 `Dockerfile` 与 `deploy.sh` 已删除：前者以 root 运行、基础镜像没有锁定摘要，后者找不到 Gradle 的产物，也不会用 HTTPS 探活。

## 本批可观测性接入

可观测性自服务版本 `1.1.3` 接入（当时公共能力精确消费 `com:utils:1.6.2`，并由公共包传递引入轻量 `com:fleet-observability:0.1.2` 的安全 HTTP 终态事件），当前版本与依赖见文末的版本记录。公共制品先完成 Maven Local 验证，再按对应 main 确定提交发布远端；目标环境的实际采集与全链读回单独验收。九服务共享 `actuator.yaml` 暴露 health/info/prometheus；除 health 外仍要求 `actuatorReq` 运维令牌，空值或错误值失败关闭。`logging.yml` 使用 ECS 固定字段白名单，未知 MDC、原始消息、正文和异常不进入采集结果；OTel agent 标准 `trace_id/span_id` 与业务会话 ID 分开。应用指标带固定 application/environment 标签，禁止动态业务 ID。

Admin/Zipkin 模板与三 profile 的 imports 已退役。服务 JVM 的可选 OTel agent 由统一启动入口负责，不通过全局 JAVA_TOOL_OPTIONS 注入 Gradle 或测试。部署时 Java 指标只由 Micrometer Prometheus 提供，OTEL_METRICS_EXPORTER 与 OTEL_LOGS_EXPORTER 均为 none；监控组件、配置发布和实际采集仍须独立验证。回滚须恢复匹配的制品与配置，先恢复旧 dataId 再回退旧消费者，不能用已删除的配置项假装完成回滚。

个人业务 PostgreSQL 迁移基线服务版本为 `1.1.0`，首版公共库为 `com:utils:1.6.0`（传递安全采集库 `com:fleet-observability:0.1.1`）。版本和本机构建通过不代表目标环境已切库，正式迁移与运行态验收另行记录。

个人 Java 服务已移除 XXL-JOB 依赖、执行器配置与演示任务，不再读取 `xxl-job.yaml`。Conductor OSS 作为 NAS 独立服务通过 REST 接入；当前未接入业务 Java 调度接口，不添加 Java 21 SDK 或虚构任务开关。其他环境仍使用的 NAS 容器不由本次个人源码退役处理。

## PostgreSQL 启动修复补丁

PostgreSQL 启动修复补丁版本为 `1.1.2`，公共依赖精确固定 `com:utils:1.6.2`，接入 PostgreSQL/Druid 超时单位修复及事务化、失败即拒绝启动的 DDL 执行。原定连接 3 秒、读取 30 秒预算保持，RPC 契约 `com:rpc-api:1.0.7` 与轻量采集库 `com:fleet-observability:0.1.2` 保持。公共制品、Jar 构建、服务器与 IDEA 原生启动须分别验证，修改依赖不代表目标环境已恢复。

本次公共观测补丁通过 `com:utils:1.6.2` 精确传递 `com:fleet-observability:0.1.2`，修复 Servlet Security 在 ERROR 分派中再次拒绝导致终态缺失的问题；认证和错误响应保持。源码与测试通过后，目标进程和追踪/日志联结仍须单独读回验收。

`1.1.5` 为第1阶段底座升级：Java 21、Gradle 9.9.1、Spring Boot 4.0.9、Spring Cloud 2025.1.4、Nacos 客户端 3.3.0，公共依赖 `com:utils:1.6.6`（传递 `com:fleet-observability:0.1.4`）与 `com:rpc-api:1.0.9`，OTel BOM 1.67.0 对齐 Java agent 2.33.1。业务接口与配置不变；运行环境须为 Java 21。

`1.1.7` 将公共依赖升到 `com:utils:1.6.7`：修复 Dubbo 上下文透传过滤器拿不到 Spring 绑定的灰度与租户配置（提供方误拒全部灰度授权、灰度实例不带授权也放行、自定义租户头名不生效），本服务代码不变。

`1.3.0` 为第5阶段（不兼容）：入站认证换成 Keycloak。`com:utils` 升到 `2.0.3`，服务成为标准资源服务器（只收 RS256、Keycloak 签发方、受众 `github-api`，业务上下文经 user 服务取得），三套 profile 不再导入 `security-jwt.yaml`，`com:rpc-api` 升到 `2.0.0`。Dubbo 提供的记忆接口不受影响。

`1.3.1` 将 `com:utils` 升到 `2.0.5`，修复业务上下文的 Dubbo 引用：此前 utils 把引用写成资源服务器自动配置里的嵌套配置，本服务主类在 `com.kellen` 包、默认组件扫描覆盖 utils，嵌套配置被提前当作普通配置处理，早于 `@EnableDubbo` 登记引用注解处理器，引用建不出来，所有用户令牌都按“用户不存在”返回 401（2.0.4 改为单独的自动配置，只由 imports 文件加载）；引用与本服务其他 Dubbo 引用一样在启动时不初始化（2.0.5，`init = false`），第一次需要业务上下文的请求才初始化并连接。本服务代码不变。

`1.3.2` 去掉 dev、test、prod 三套配置里 Nacos 账号与口令的默认值（原为 `nacos`，即 Nacos 管理员账号）：`custom.nacos-username`、`custom.nacos-password` 只引用 `GITHUB_NACOS_USERNAME`、`GITHUB_NACOS_PASSWORD`，缺值时启动即失败，不再静默以管理员登录（CWE-1392 默认凭据）；值由私有环境提供（IDEA 的 env 文件、Jar 的 application.properties 或容器同名环境变量）。

`1.3.3` 将 `com:utils` 升到 `2.0.6`：服务没配受众时只收受众含 `github-api` 的令牌（落实“受众默认 github-api”，漏配不再变成不校验受众）；本服务的 Nacos 配置照旧显式写受众，行为不变。

`1.3.4` 将 `com:utils` 升到 `2.0.8`（第 5 阶段推迟的小问题）：令牌有效但 user 里没有该用户时由 401 改 403「账号未开通」，网关 BFF 不再反复重新登录；资源服务器核对令牌的 `user_id` 属于它的 `sub`（OIDC Core §5.7），不一致回 403；`iat` 必须有且不能晚于当前时间 60 秒以上；没有业务上下文提供方时启动失败。测试改用 utils 发布的测试夹具 `FakeIssuer`（`com:utils:2.0.8:test-fixtures`），不再自带副本。

`1.3.5` 为第6阶段第三部分（不兼容）：`com:utils` 升到 `2.0.9`，实体基类的排序字段 `sorting` 改名 `sort`；V6 把 7 张记忆表的 `sorting` 列改名 `sort`（列注释、默认值与数据随列保留，无相关索引），表结构测试加 `noTableKeepsSortingColumn`，编码规范与示例同步改名。迁移与回退见上文 DDL 一节的“排序列改名”。

`1.3.6` 将 `com:utils` 升到 `2.1.0`（修 C0110）：资源服务器经 Dubbo 向 user 取业务上下文时，请求还没到 user 的失败（Triple 连接断开待重连的 UNAVAILABLE、没有可用提供方）按指数退避加抖动重试，不再第一次就回 503；接口、配置与 Dubbo 引用不变。

`1.3.7` 将 `com:utils` 升到 `2.1.1`：全部同步 Dubbo 调用改由调用端统一重试——请求没发出（连接待重连、提供方暂被移出可用列表）时在这次调用的超时内退避重试；提供方声明了幂等的方法，请求发出后的连接类失败也重试，最多 3 次并受重试预算约束；超时与业务异常不重试，2.1.0 的业务上下文查询重试随之去掉。同时把 `MemoryRetrievalRpcService.retrieve` 声明为幂等：它不改记忆本身，每次执行只写审计事件与检索评估两种执行记录，按 RFC 9110 §9.2.2 不影响幂等；其余三个含写操作的服务不声明，测试一并锁定。

`1.3.8` 将 `com:utils` 升到 `2.1.2`：关掉 Dubbo 自带的 Spring Security 认证传递，调用方的认证对象与访问令牌不再随 Dubbo 调用出服务；灰度授权在认证之前写入，认证阶段取业务上下文的 Dubbo 调用按灰度路由，本机经网关的请求不再因选不到提供方返回 503；业务上下文缓存按灰度和稳定分开（Redis 键加路由段），灰度核验没通过的请求不经过缓存。本服务代码不变。

`1.3.9` 将 `com:utils` 升到 `2.1.3`：加服务身份与 Dubbo mTLS（设计第一期），缺省 `off`、行为与 2.1.2 相同。Nacos 分组 `FLEET_SECURITY` 的策略改成 `permissive` 或 `strict` 并重启后，本服务用 OpenBao 签发的证书（`spiffe://github-dev/ai-memory`，24 小时，到期前自动续期）与其他服务做双向 TLS，提供方按策略里的调用方名单放行；私有目录、OpenBao 地址、信任包指纹三个值走 OS 环境变量（`FLEET_SECURITY_IDENTITY_DIRECTORY`、`FLEET_SECURITY_IDENTITY_OPENBAO_URI`、`FLEET_SECURITY_IDENTITY_BUNDLE_SHA256`，见 kellen-workspace `docs/service-environment.md`）。本服务代码不变。

`1.4.0` 将 `com:utils` 升到 `2.1.4`：修 2.1.3 在 `permissive`、`strict` 下拒掉 Dubbo 自己取提供方元数据的调用：元数据引用不带过滤器链，建流时线程上没有期望，2.1.3 按“没有期望”拒绝；2.1.4 起按这次调用自带的接口名用同一规则求期望（框架接口接受信任域内任意身份）。本服务代码不变。版本按 VERSIONING_SPEC 的逢 9 进位从 `1.3.9` 升到 `1.4.0`，不是新的发布线。

`1.4.1` 将 `com:utils` 升到 `2.1.5`：收掉服务身份第一期补审的问题：启动模式不是 `off` 时，服务或引用最终的 filter 配置去掉了身份过滤器就启动失败；不经过滤器链的调用只认 Dubbo 取元数据的 `MetadataService`、`MetadataServiceV2`，其余按“没有期望”拒绝；推送的安全策略按 SPIFFE ID 校验，写错不再中断配置刷新，启动时策略不合法直接启动失败；续期遇到虚拟机错误先记 ERROR，OpenBao 客户端的 HTTP 调试日志会带出凭据时记 WARN。本服务代码不变。

`1.4.2` 将 `com:utils` 升到 `2.1.6`：修 2.1.5 的回归：2.1.5 的身份过滤器守卫把 Dubbo 自己在内部模块导出的 `MetadataService`、`MetadataServiceV2`（Dubbo 固定 `filter=-default`）也拦下了，提供方不导出元数据服务，消费方本地元数据缓存未命中时找不到服务；2.1.6 起守卫只放过内部模块里这两个接口，业务模块里的同名接口与 Dubbo 其他内部服务照常核对。本服务代码不变。

`1.4.3` 将 `com:utils` 升到 `2.1.7`：收掉服务身份第一期推迟的 7 条小问题：建流时连接未就绪（取不到连接、握手没在本次调用剩余时间内完成、握手途中断开）不再算身份拒绝，标“未发出”交给统一重试；injvm 调用按本地放行，引用不是 Triple 协议族（tri、grpc）的远程协议两种模式都拒绝，没写协议的引用限定为 tri,grpc；身份文件换证书刷盘，启动时私钥与证书不配对用 AppRole 重新取证；运行中改用 AppRole 时先核对信任包指纹；换证书刷新连接时保住并发的断线重连。本服务代码不变。

`1.4.4` 将 `com:utils` 升到 `2.2.2`（服务身份第二期：内部 HTTP mTLS）：本服务代码不变。Nacos `FLEET_SECURITY` 策略里 `fleet.security.http.mode` 不是 `off` 时，HTTP 端口（含 Actuator）改 HTTPS、出示本服务证书、要客户端证书但不强制（`client-auth: want`），按策略表的 HTTP 部分核对调用方的 SPIFFE 身份：permissive 只记“本该拒绝”，strict 回 403；原有的访问令牌与运维令牌照旧。启动模式按 JVM 锁定，启动时 off 的 JVM 一直是明文；信任域改读共用键 `fleet.security.trust-domain`。CI 固定到 utils 发布提交 fbe4f86。utils 2.2.2 起身份过滤器挂到每一条安全链，HTTP 启动模式不是 off 时有链缺它就启动失败；内部 HTTP 客户端在 TLS 模式下不按注册中心元数据退回明文。

`1.4.5` 将 `com:utils` 升到 `2.2.5`（服务身份第三期：用户上下文令牌）。召回（Dubbo `MemoryRetrievalRpcService.retrieve` 与 HTTP `POST /api/ai-memory/retrievals`）的调用方改取传输层验过的身份，请求体的 `caller` 不再必填、也不读：审计事件 `ai_memory_event` 与召回评估 `ai_memory_retrieval_eval` 的 `caller` 记发起方（事务令牌的 `req_wl`，没有令牌时同直接调用方），新列 `direct_caller`（迁移 V7，只加可空列）记直接调用方（mTLS 对端证书的服务身份；路径不是恰好一段的身份记完整 SPIFFE ID）。经网关的 HTTP 召回没有事务令牌，两列都记 HTTP mTLS 对端（网关）；HTTP 模式 off 时两列为空。策略表把召回接口标了 `user-context: required` 时，提供方过滤器验过事务令牌并把用户上下文与令牌租户绑到线程上：请求里的 `userId`、`tenantId` 须与令牌一致，`fleet.security.user-context.mode` 为 strict 时不一致的召回被拒（`user_mismatch`、`tenant_mismatch`，不读记忆、不写审计），permissive 只记“本该拒绝”（指标 `fleet.user.context.decisions`），off 不核；没有令牌不核。绑了用户上下文之后，审计与评估行的 `create_by`、`update_by`、`create_dept` 填真实用户（之前为空），召回读到的行不变（数据权限只作用于认证三张表，租户取令牌租户，与附件租户相同）。候选、短期记忆、治理与向量重建照旧取请求体的 `caller`。新增的测试在 H2（PostgreSQL 模式）上跑真实 Mapper、租户与数据权限插件和审计字段自动填充，表结构按迁移重放（仅测试依赖）。CI 固定到 utils 发布提交 a1acfe7。回滚：装回 1.4.4（V7 只加可空列，旧版本不读也不写它，不用回退迁移）。

`1.4.6` 将 `com:utils` 升到 `2.2.6`（服务身份第三期终审修复）：本服务代码不变。取不到事务令牌的公钥集合时，验证报暂不可用（strict 回 503），不再记成令牌无效；沿用入站事务令牌、请求又没带租户头时，按令牌里的租户取业务上下文。回滚：退回 `1.4.5`。

`1.4.7` 将 `com:utils` 升到 `2.3.0`，Spring Boot 升到 `4.1.3`、Spring Cloud 升到 `2025.1.5`（4.0.x 的免费支持 2026-12-31 结束）：本服务生产代码不变。Boot 4.1 把 OAuth2 资源服务器的自动配置拆成解码器与过滤器链两个类，测试里的类名一换二，行为不变。回滚：退回 `1.4.6`（Boot 4.0.9、utils 2.2.6）。

`1.4.8` 将 `com:utils` 升到 `2.4.0`（S3 兼容存储改用 AWS SDK v2、删除 MinIO，本服务不用对象存储）：生产代码、接口与配置不变。表结构测试移到 `src/integrationTest`，改由 CI 起临时 PostgreSQL 18 容器，不再需要 NAS 上的测试库和 `FLEET_PG_TEST` 开头的环境变量；CI 逐类核对实际执行数，有跳过就失败；本机没有 Docker 时整类跳过。单元测试与容器测试共用的实体清单放在 `src/testFixtures`。回滚：退回 `1.4.7`（utils 2.3.0），没有数据库变更。

`1.4.9` 将 `com:utils` 升到 `2.5.0`（服务间熔断、并发上限与超时，kellen-workspace 设计稿 `docs/superpowers/specs/2026-12-15-service-resilience-design.md`，异常整形见补充设计 `docs/superpowers/specs/2026-12-16-provider-exception-transport-design.md`）：本服务生产代码与接口不变。

- 等数据库连接最多 1 秒（`application.yml` 的 `max-wait`，原 3 秒），比 Dubbo 调用方先放弃（ai-agent 召回等 3 秒）。新用例 `DataSourcePoolBudgetTest` 按 `application.yml` 实际建出 master、gray 两个池再核对；键名写错时 Druid 退回无限等待，用例同样失败。
- 作为 Dubbo 提供方：每个进程同时处理的请求最多 32 个，enforce 档下超出立即回 `RESOURCE_EXHAUSTED`，调用方不重试。出口统一整形异常，调用方只收到 `RpcException` 的码与消息、Triple 状态异常，或一句固定的 `Internal error processing <接口简名>#<方法名>`。本服务代码里抛出的失败，如召回策略核对请求体的 `userId`、`tenantId` 与事务令牌不一致（`user_mismatch`、`tenant_mismatch`）、必填参数为空，调用方以前能看到原异常的类名与消息，现在只看到那句固定的话，原异常只记在本服务的 ERROR 日志。utils 过滤器层的拒绝（如入站事务令牌核对不过时的 `User context rejected: …`）本来就是 `RpcException`，码与消息照旧传到调用方。ai-agent 召回失败本来就按空记忆继续，灰度请求照旧直接报错，行为不变。
- 作为调用方：本服务代码自己不发出站调用，出站都经 utils：经 Dubbo 向 user 取业务上下文；经内部 HTTP 向 user 申请事务令牌（经网关来的 HTTP 请求在业务上下文缓存没命中时先申请）、取事务令牌公钥（核对入站事务令牌用，有缓存）。enforce 档下 Dubbo 按接口全名、内部 HTTP 按服务名 `user` 熔断，都分泳道，同时在途最多 50 个。申请令牌与取公钥共用目标 `user`，它的熔断打开期间两者都立即失败，经网关来的 HTTP 请求在缓存没命中时取不到业务上下文，用户上下文模式 strict 时回 503。内部 HTTP 的连接超时由 5 秒改为 2 秒，申请令牌与取公钥每次整次仍最多 5 秒。
- 开关在 Nacos `traffic-governance.yaml` 的 `fleet.resilience`（off、observe、enforce），没配时 off，改了不用重启。Redis、Keycloak 公钥、内部 HTTP 的超时一并收紧，改了要重启。各键见 [环境配置规范](docs/ai-coding/ENVIRONMENT_CONFIG_SPEC.md)「服务间熔断与超时（utils 2.5.0 起）」。
- 容器测试依赖 `com:fleet-test-support:1.1.0`。CI 固定到 utils 发布提交 3096526。

回滚：先把 `fleet.resilience.mode` 改回 observe 或 off（utils 2.4.0 解不出过载状态），再退回 `1.4.8`（utils 2.4.0），`max-wait` 随之回到 3 秒；没有数据库变更。

`1.5.0` 去掉 dev、test、prod 三套配置里 Nacos 地址的默认值（原为开发环境 Nacos 的私网地址，公开仓库不该带）：`custom.nacos-ip` 先读 `GITHUB_NACOS_DEV_SERVER_ADDR`、再读 `GITHUB_NACOS_SERVER_ADDR`，两者都缺时启动即失败（Nacos 配置解析报 `illegal URI: http://${GITHUB_NACOS_SERVER_ADDR}/…`），不再静默连到写在仓库里的地址；值由私有引导文件 `config/application-dev.*`、托管启动的 application.properties 或同名环境变量提供。生产代码与接口不变。回滚：退回 `1.4.9`（熔断限流那一版，仍带默认地址）。

`1.6.0` 环境由部署时给：三个 profile 的 Nacos 地址只读 `GITHUB_NACOS_SERVER_ADDR`，命名空间（也就是环境名）只读 `GITHUB_NACOS_NAMESPACE`，都不带默认值，仓库里不再写环境名；`GITHUB_NACOS_DEV_SERVER_ADDR`、`GITHUB_NACOS_DEV_NAMESPACE` 不再读，升级前先把私有引导文件或进程环境里的键名改过来、补上命名空间。同一份制品靠这组变量部署到任意环境：开发机用私有引导文件，服务器与容器用进程环境变量，Kubernetes 用 values 与 Secret。`com:utils` 升到 `2.6.0`（`com:fleet-identity` `1.3.0`：可以用 Kubernetes 服务账号令牌向 OpenBao 取证；策略文件可放行没有证书的存活、就绪探针，缺省关），同一版起 Nacos 里的地址与端口只写在共享地址表 `reuse-configuration.yaml` 一份里，换服务器只改它，生产代码与接口不变。回滚：退回 `1.5.0`（utils `2.5.0`）并把键名改回去（utils 的配置校验脚本只认新键名，各仓库与 utils 一起退），没有数据库变更。

`1.6.1` Nacos 连接信息写回引导配置（维护者 2026-12-25 定）：dev、test、prod 三个 profile 的 `custom.nacos-ip`、`custom.namespace`、`custom.nacos-username`、`custom.nacos-password` 改成 `${变量:缺省值}`，拉下代码、选好 profile 就能连上，不再靠开发机上的私有文件。每个 profile 只连自己的环境：dev 连 `github-dev`、test 连 `github-test`、prod 连 `github-prod`，账号是该环境的应用账号 `<环境名>-app`；dev 与 test 带口令缺省值，生产环境还没有建、prod 的口令仍由部署给。同名变量 `GITHUB_NACOS_SERVER_ADDR`、`GITHUB_NACOS_NAMESPACE`、`GITHUB_NACOS_USERNAME`、`GITHUB_NACOS_PASSWORD` 照旧可以覆盖（OS 环境变量优先于私有引导文件，私有引导文件优先于缺省值），服务器、容器与 Kubernetes 的部署方式不变。本仓库公开，写进来的地址与口令随之公开，靠的是这台 Nacos 只在内网可达；换地址或口令时 9 个服务一起改，utils 的配置校验会点名漏改的服务。生产代码与接口不变，不需要改私有文件，也不需要为这一版重启。回滚：退回 `1.6.0`（utils 的配置校验脚本只认新写法，各仓库与 utils 一起退），没有数据库变更。

`1.6.2` 跟 `com:utils:2.6.1`（`fleet-identity` 1.3.1）：1.3.0 取证书续期抖动用的随机算法在 `jdk.random` 模块里，只带 JRE 的镜像没有这个模块，服务在容器里一启动就失败；1.3.1 改用 `java.util.Random`。开发机跑完整 JDK，行为不变。镜像由 utils 的可复用流水线构建，见“服务镜像”一节。生产代码与接口不变，不需要改私有文件，也不需要为这一版重启。回滚：退回 `1.6.1`（它做成的 JRE 镜像起不来），没有数据库变更。

`1.7.0` 只有一份环境配置，按名单和比例走灰度（维护者 2026-12-26 定；`com:utils` 升到 `2.7.0`）：引导配置只剩 `application.yml` 与 `application-prod.yml`，缺省 profile 就是 `prod`；`application-dev.yml`、`application-test.yml` 删除，再写 `APP_ENV=dev` 或 `test` 会启动失败。连的还是原来 dev 那一套环境，四项缺省值与覆盖用的变量不变；私有引导文件 `config/application-dev.yml` 不再需要，移走。不给 `APP_ENV` 起的是正常实例，灰度实例用 `APP_ENV=prod,canary`；谁走灰度由 Nacos `canary.yaml` 决定，改了不用重启。开发机专用的那一套本机灰度（Nacos `local-canary.yaml`）去掉。本服务代码不变。上线前先发布 Nacos 的 `canary.yaml` 与 `traffic-governance.yaml`。回滚：退回 `1.6.2`，移走的私有引导文件放回去；没有数据库变更。

`1.7.1` 跟 `com:utils:2.7.1`：Dubbo 升到 3.3.8，消费端的 TLS 上下文由 utils 直接交给 Dubbo，两处过渡补丁随之撤掉。本服务代码、接口与配置不变，没有数据库变更；新旧版本能混着跑。回滚：退回 `1.7.0`。

`1.7.2` 跟 `com:utils:2.7.2`：响应已经开始输出以后才出错的，不再当成处理完了：由 utils 自动装上的 `CommittedResponseExceptionResolver` 断开连接、记一条错误，调用方会报错，看得出没收全；对方自己断开的只记 DEBUG。还没开始输出的不变。本服务代码、接口与配置不变，没有数据库变更；新旧版本能混着跑。回滚：退回 `1.7.1`。
