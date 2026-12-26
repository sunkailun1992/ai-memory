# GitHub 环境配置入口规范

个人项目与美联公司开发环境分别维护。代码只用 main（正式主干）和短功能分支，不再建 test、preprod 长期分支（见 `BRANCHING_SPEC.md`）；Git 分支不切换 Spring profile 或 Nacos namespace，也不代表环境已部署。公共约定以 utils 的 `docs/ai-coding/ENVIRONMENT_CONFIG_SPEC.md` 为准，这里只写本仓库用得到的。

引导配置只有两个文件。原来的 dev、test、prod 三份并成了一份（维护者 2026-12-26 定），不要再加别的 profile：

| 文件 | 内容 |
|---|---|
| `application.yml` | 端口、服务名、缺省分组、`spring.profiles.active: ${APP_ENV:prod}`；另有连接池、Seata 与 Flyway 的固定参数（库地址与账号在 Nacos 的 `ai-memory-spring.yaml`） |
| `application-prod.yml` 第一段 | 连 Nacos 的四项、config 与 discovery 的绑定、`spring.config.import` 清单 |
| `application-prod.yml` 第二段 | 带 `spring.config.activate.on-profile: canary`，只写灰度实例与正常实例不同的几项 |

`APP_ENV` 不给或给 `prod` 是正常实例，本机、服务器、容器、Kubernetes 都一样；给 `prod,canary` 是灰度实例。灰度怎么选人、怎么开关、写代码要守什么，见 utils 的 `docs/ai-coding/CANARY_SPEC.md`。

连 Nacos 的四项写在 `application-prod.yml` 里当缺省值（维护者 2026-12-25 定，不要再去掉），拉下代码就能连上，都能用同名变量覆盖：

| 配置键 | 取值 |
|---|---|
| `custom.nacos-ip` | `${GITHUB_NACOS_SERVER_ADDR:<现在这台 Nacos 的 host:port>}` |
| `custom.namespace` | `${GITHUB_NACOS_NAMESPACE:github-dev}` |
| `custom.nacos-username` | `${GITHUB_NACOS_USERNAME:github-dev-app}` |
| `custom.nacos-password` | `${GITHUB_NACOS_PASSWORD:<应用账号的口令>}` |

- 命名空间 ID 就是环境名。现在只有一套环境，名字沿用最早的 `github-dev`，它就是正式在用的那一套。账号是应用账号，不是管理员。
- 本仓库公开，写在这里的地址与口令随之公开，靠的是这台 Nacos 只在内网可达。换地址或口令时 9 个服务一起改，utils 的配置校验会点名漏改的服务。
- 覆盖时进程环境变量优先，其次是工作目录下私有的 `config/application-prod.yml`（也可用 `.yaml` 或 `.properties`；并存时以 `.properties` 为准；权限 0600，已加入 `.gitignore`），都没有才用缺省值。服务器、容器与 Kubernetes 用进程环境变量（Kubernetes 经 values 与 Secret）。IDE 的 working directory 必须是本仓库根目录，`bootRun` 默认就是。
- 变量设成空串不算没提供：不报错、也不用缺省值，Nacos 客户端把空地址回落到 127.0.0.1:8848、把空命名空间当成 public。不要留空的键。
- `GITHUB_NACOS_DEV_SERVER_ADDR`、`GITHUB_NACOS_DEV_NAMESPACE` 与更早的 `NACOS_NAMESPACE` 都不再读。不得指向公司 dev 临时替代。

真实中间件、业务开关和密钥都在 Nacos，不将业务配置搬回引导配置。

config 与 discovery 共用 custom.nacos-ip/custom.namespace。Dubbo、Nacos AI Registry 和 Prompt SDK 也必须显式引用它们；独立 SDK 的 username/password 不能假设继承 Spring Cloud 配置。Gateway 不承担业务认证。

个人环境的可提交模板、私有渲染、CAS 发布、数据库与统一 X File Storage 入口统一见同级 utils/ops/README.md。渲染用的私有输入保存在 ~/.config/kellen-github/，不进 Git。前端不连接 Nacos，后端 base URL 沿用 http://localhost:7100。

当前个人 Nacos 的控制台使用 18080，Spring Cloud/SDK server-addr 使用 8848，客户端 gRPC 使用 9848；控制台 URL 不能直接作为 server-addr。管理员账号与别的凭据只放在部署方的私有输入里（本机私有文件、目标机的环境文件或集群 Secret），不进仓库。

只读校验：在 utils 运行 python3 ops/scripts/verify_configuration.py。发布前读回旧配置，已有内容更新必须 CAS；发布后逐项读回，不能以命令成功代替运行验收。

## 服务间熔断与超时（utils 2.5.0 起）

本服务没有自己新增的键。下表是 utils 2.5.0 带来、对本服务生效的键，以及本仓库改了取值的 `max-wait`；各键的完整说明与模板值见同级 utils 的 `docs/ai-coding/ENVIRONMENT_CONFIG_SPEC.md`「服务间熔断与超时（2.5.0 起）」。只有 `fleet.resilience.*` 改了不用重启（Nacos 推送后整组重读，校验通过才换上），其余的改了要重启本服务。

| 键 | 在哪 | 取值 | 本服务用在 |
|---|---|---|---|
| `fleet.resilience.mode` | `DEFAULT_GROUP/traffic-governance.yaml` | 没配时 off；模板上线时 observe，2026-12-23 起 enforce | 熔断与并发上限的开关：off 不统计也不拒绝，observe 只记不拒，enforce 生效 |
| `fleet.resilience.breaker.*`、`fleet.resilience.targets."[目标]".*` | 同上 | 没配时最近 10 次、至少 5 次、失败率 50%、打开 10s | 本服务作为调用方：资源服务器经 Dubbo 向 user 取业务上下文（目标是接口全名）；经内部 HTTP 向 user 申请事务令牌、取事务令牌公钥（两者共用目标，服务名 `user`）；enforce 档下都按目标与泳道熔断 |
| `fleet.resilience.max-concurrent-calls` | 同上 | 没配时 50 | 同上，enforce 档下每个目标、每个泳道同时在途的调用 |
| `fleet.resilience.max-concurrent-requests` | 同上 | 没配时 32 | 本服务作为 Dubbo 提供方，每个进程同时处理的请求；enforce 档下超出回 `RESOURCE_EXHAUSTED` |
| `spring.data.redis.timeout`、`spring.data.redis.connect-timeout` | `DEFAULT_GROUP/redis.yaml` | 没配时 Redisson 3 秒、10 秒；模板 1s、2s | utils 的业务上下文缓存等 Redis 访问；Redisson 只重发 1 次写在 utils 代码里，不是配置项 |
| `fleet.security.oauth2.jwk-set.connect-timeout`、`fleet.security.oauth2.jwk-set.read-timeout` | 本服务没写，用缺省 | 2s、5s（读是整次请求的时限） | 资源服务器取 Keycloak 元数据与公钥 |
| `fleet.http.internal.connect-timeout` | 本服务没写，用缺省 | 2s | 内部 HTTP（`FleetInternalHttp`）连 user：申请事务令牌、取事务令牌公钥；这两种调用整次 5 秒写在 utils 代码里，不读 `fleet.http.internal.read-timeout` |
| `spring.datasource.dynamic.druid.max-wait` | 本仓库 `application.yml`（Nacos `ai-memory-spring.yaml` 写了同名键时以它为准，模板没写） | 1000 毫秒（原 3000）；不写时 Druid 无限等待 | master、gray 两个池借连接最多等的时间，比 Dubbo 调用方的 3 秒先放弃 |
