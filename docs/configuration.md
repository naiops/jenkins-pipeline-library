# 配置与运行行为

## Jenkins 和 Agent

| 用法 | Jenkins 与 Agent 依赖 |
| --- | --- |
| 所有用法 | Pipeline、Pipeline: Groovy Libraries、Git 插件及能访问共享库与业务仓库的 SCM 配置。Unix Agent 具备 `sh`、Git 和构建所需工具。 |
| 声明式示例 | Pipeline: Declarative。配置 `build.junitReports` 或执行完整示例需 JUnit 插件，人工审批需 Pipeline: Input Step。 |
| YAML 模板 | Pipeline Utility Steps 的 `readYaml`。多环境和多目标配置含 YAML 列表，应使用该插件。 |
| Kubernetes 模板 | Kubernetes 插件、已配置的 Kubernetes Cloud、可用的 ServiceAccount 和 [Pod 模板](../resources/io/naiops/pod-templates/ci-agent.yaml) 指定的镜像。 |
| 扫描、镜像、供应链 | 按阶段准备 Trivy、Docker / Docker Buildx / Kaniko、Crane、Syft 与 Cosign。Buildx 推送还需 `jq`。SonarQube 模式还需 Jenkins 的 SonarQube 插件、分析步骤与完成回调。 |
| GitOps、通知 | Credentials Binding 用于库的 HTTPS Git 和 Bearer 凭据绑定。Agent 具备 Git 或 `curl`，能访问对应服务。 |

## 模板的启动参数

`naiopsCiPipeline` 本身用 Scripted Pipeline 的 `node` 和 `stage` 编排。在 Jenkinsfile 顶层调用它。它先分配 Agent，再检出业务仓库并加载 YAML，因此下表的参数从调用处读取。

| Jenkinsfile 顶层参数 | 默认值与行为 |
| --- | --- |
| `configFile` | `.naiops/pipeline.yaml`。文件缺失时继续使用默认值与传参，最终配置仍需有 `service`。 |
| `agentMode` | `label`。可用 `kubernetes`。 |
| `agentLabel` | 空字符串。label 模式下选择任意可用 Agent，指定标签可确保工具齐备。 |
| `timeoutMinutes` | 45，范围 1–240。计时在获得工作节点后开始。 |
| `cleanWorkspace` | `true`。设为 `false` 时跳过检出前的工作区清理。 |
| `podTemplateResource` | `io/naiops/pod-templates/ci-agent.yaml`。只供 Kubernetes 模式使用，路径指向共享库的 `resources/`。 |

```groovy
@Library('naiops') _

naiopsCiPipeline(
    configFile: '.naiops/pipeline.yaml',
    agentMode: 'kubernetes',
    timeoutMinutes: 30
)
```

Pod 中 `maven` 容器跑 Maven/Gradle，`node` 容器跑 npm/Yarn，`trivy` 容器跑扫描，`kaniko` 容器跑 Kaniko。Go、Docker/Buildx、Syft/Cosign、GitOps 和通知走默认 Agent 容器，需要自行提供工具；Gradle Wrapper 和 Yarn 可用性也取决于项目和镜像。Pod 模板自带的 `jenkins-agent` ServiceAccount 和镜像清单需按集群核对。

## 检出后读取的配置

[内置默认配置](../resources/io/naiops/defaults/config.yaml) 由 `ConfigLoader` 合并项目 YAML 与 Jenkinsfile 的同名 Map 入参。Map 递归合并，列表整体替换，空值跳过。可用 `NAIOPS_GITOPS_REPO_URL` 和 `NAIOPS_AIOPS_WEBHOOK_URL` 提供环境后备值。业务 YAML 和 Jenkinsfile 的显式值优先。阶段配置使用 YAML 映射，开关使用不带引号的 `true`/`false`。

| 配置 | 配置项与默认行为 |
| --- | --- |
| `service` | 必填，构建清单和回执的服务标识。 |
| `build` | `tool` 默认 `npm`，`dir` 默认工作区根目录，`timeoutMinutes` 默认 25。可设置 `junitReports` 发布 JUnit XML，路径以 `build.dir` 为基准。独立调用 `naiopsBuild` 还可传 `env` 列表。 |
| `archive` | 默认开启，`artifacts` 默认 `dist/**`，其他构建工具必须核对产物位置。`manifest: false` 关闭最终清单，业务产物和 `revision.txt` 仍按归档设置处理。 |
| `qualityGate` | 默认关闭。开启后支持 `mode`（`fs`、`image`、`config`）、`target`、`severity`、`ignoreUnfixed`、`failOnViolation`、`reportFile`、`archiveReport`、`sonarEnabled`、`sonarTimeoutMinutes`。模板在构建镜像之前执行该阶段；扫描本次镜像请使用独立步骤。Trivy 非零退出时仍会尝试归档已生成的报告。 |
| `image` | 默认关闭。开启时填写完整 `repository`，可选 `builder`（默认 `kaniko`）、`tag`（默认源码 SHA 前 12 位）、`dockerfile`、`context`、`push`、`digestFile`、`timeoutMinutes`。Registry 读写身份由专用 Agent 提供。推送后通过 Crane 核对 Registry 中的标签与不可变引用，二者须与构建器回传的摘要相同。 |
| `supplyChain` | 默认关闭，开启时要求启用镜像构建和推送，拿到镜像摘要后执行。支持 `sbomEnabled`、`sbomFormat`、`sbomFile`、`archiveSbom`、`signEnabled`、`cosignKey`。缺省生成 CycloneDX JSON，签名需显式启用。 |
| `gitops` | 默认关闭。开启时要求启用镜像构建和推送，并填写 `repoUrl` 与 `filePath` 或 `environments`。默认分支 `main`，`retryCount` 默认 2，`dryRun` 默认 `false`。生产接入应明确设置 `allowedBranches` 与审批要求。 |
| `notify` | 默认关闭。支持单个 `webhookUrl` 或 `targets` 列表，目标格式为 `generic`、`feishu`、`dingtalk` 或 `slack`。`credentialsId` 指向 Bearer Token。默认 `bestEffort: true`。带 Bearer 凭据的目标必须在发布策略中登记完整 HTTPS URL 与凭据 ID。 |

默认文件中 `pipeline.*` 和 `checkout.*` 有预留字段。当前模板固定以 2 次尝试和 10 分钟超时调用检出；并发限制、构建保留策略由 Job 或自定义 Jenkinsfile 配置。项目 YAML 中 `pipeline.agentMode` 参与校验，Agent 选择依照 Jenkinsfile 的顶层参数。

### 构建命令与产物

| `build.tool` | 固定命令 | 归档建议 |
| --- | --- | --- |
| `npm` | `npm ci`、`npm test`、`npm run build` | 按实际输出填写，例如 `dist/**` |
| `yarn` | Yarn 1 用 `yarn install --frozen-lockfile`，新版用 `yarn install --immutable`，之后执行 `test` 与 `build` | 按实际输出填写，例如 `dist/**` |
| `maven` | 优先用可执行的 `./mvnw`，否则用 `mvn`，参数为 `-B clean verify` | 例如 `target/*.jar` |
| `gradle` | `./gradlew --no-daemon clean build` | 例如 `build/libs/*.jar` |
| `go` | `go test ./...`、`go build ./...` | 若项目没有另行产出文件，模板设 `archive.enabled: false` |

归档路径相对于工作区根目录。比如设置 `build.dir: services/order` 后，JAR 路径可写成 `services/order/target/*.jar`。无匹配业务产物时，归档会失败。库校验传入的匹配模式，业务项目需保证模式匹配到的目录只包含允许归档的内容。

### JUnit 报告

```yaml
build:
  tool: maven
  dir: services/order
  junitReports: 'target/surefire-reports/*.xml,target/failsafe-reports/*.xml'
archive:
  artifacts: 'services/order/target/*.jar'
```

构建完成后会尝试收集配置的 XML，普通构建失败时仍会收集已有报告，且保留构建错误。构建成功但报告路径无匹配文件时，JUnit 步骤会失败。模板遇到 `UNSTABLE` 会跳过后续交付阶段。

## 发布权限

CI 与发布使用不同的 Jenkins Job、Folder 凭据作用域和 Agent。允许 PR 的 Job 只使用只读 SCM 凭据和无发布身份的 Agent。发布 Job 只检出受保护分支，关闭 PR、标签发现和并非必需的版本覆盖。限制 Job 配置、Replay、发布 Jenkinsfile 及其保护分支的修改权。仓库写权限、短期 Registry 身份、Cosign 身份或密钥由发布 Agent 管理。业务构建脚本执行期间，Agent 上已经可读的任何身份都处在同一信任域。

发布 Job 的 Jenkinsfile 顶层传入 **`releasePolicy`**。业务 YAML 只能请求允许的操作。策略缺失、源分支不在允许名单或属于 PR、标签构建时，模板跳过镜像推送、供应链、GitOps 和带凭据的通知，继续构建和归档。公开的独立写入步骤缺少发布授权时直接失败。Jenkins 的 Folder 凭据和 Agent 隔离共同提供权限边界，流水线参数与环境校验提供第二道约束。

```groovy
@Library('naiops') _

naiopsCiPipeline(
    configFile: '.naiops/pipeline.yaml',
    agentLabel: 'trusted-release',
    releasePolicy: [
        branches: ['main'],
        imageRepositories: ['registry.example.invalid/sandbox/order-api'],
        gitopsTargets: [[
            repoUrl: 'https://git.example.invalid/sandbox/gitops.git',
            branch: 'main',
            filePath: 'apps/order-api/sandbox/values.yaml',
            imageRepository: 'registry.example.invalid/sandbox/order-api',
            credentialsId: 'example-gitops-https',
            submitter: 'release-managers'
        ]]
    ]
)
```

- `branches` 使用完整 Git 分支名。Multibranch 的 `BRANCH_NAME` 优先，Git 插件返回的 `origin/` 前缀只在回退取值时去掉。策略匹配使用精确值。
- `gitopsTargets` 对仓库、目标分支、文件路径和镜像仓库组合做精确匹配。每次实际推送要求策略中的 `submitter` 审批。凭据 ID 由策略绑定，使用该凭据时要求 HTTPS URL。
- 使用签名时，发布策略提供 `signImages: true`，并可指定受控的 `cosignKey`。留空时使用 Agent 的无密钥签名身份。使用认证 Webhook 时，`webhookCredentials` 的键是 HTTPS URL，值是允许的 Jenkins Secret text ID。
- 对同一个 Registry 和仓库配置只读或推送权限。Docker 及 Buildx 需要已有登录，Crane 需要能读取推送目标。Kaniko 的执行容器还须包含 Crane 并具有对应 Registry 的读取配置，内置 Pod 需要按实际环境更换该容器镜像。

### GitOps 目标与审批

下面是模板的 dry-run 配置片段，需与实际 `service`、`build`、启用推送的 `image` 段和 Job 的发布策略组合。两个目标都应在策略中逐项登记。

```yaml
gitops:
  enabled: true
  repoUrl: 'https://git.example.invalid/sandbox/gitops.git'
  branch: main
  allowedBranches: [main]
  dryRun: true
  environments:
    - name: sandbox
      filePath: apps/order-api/sandbox/values.yaml
      requireApproval: false
    - name: staging
      filePath: apps/order-api/staging/values.yaml
      requireApproval: true
      approvalTimeoutMinutes: 15
```

- `allowedBranches` 对检出步骤返回的 `GIT_BRANCH` 做原值或去掉 `origin/` 前缀后的精确比较。省略或空列表时沿用 Job 的发布分支策略。请在实际 Job 确认 SCM 返回值，发布作业需限制受信任分支和凭据范围。
- 多环境按列表顺序处理。每个目标可覆盖 `repoUrl`、`branch`、`dryRun`。dry-run 可用 `requireApproval` 选择审批。实际推送一律审批，审批名单来自发布策略。单目标用 `gitops.filePath`。
- GitOps 脚本更新现有文件中的 `digest:` 和已有的 `revision:` 行。示例每个字段只出现一次。dry-run 仍会克隆仓库并可能创建本地提交。Argo CD 同步、健康与回滚由部署侧另行处理。

## 凭据与回执

- 库检出、业务 SCM、镜像仓库和 GitOps 分别配置访问范围。GitOps 步骤的 `credentialsId` 是 HTTPS 用户名密码绑定；SSH 使用 Agent 已获授权的 SSH 访问方式。
- `cosignKey` 是 Cosign 使用的密钥路径或支持的密钥引用，按所需方式在受控 Agent 注入。留空时走 Cosign 自身的无密钥签名流程，仍需要相应运行环境。通知的 `credentialsId` 仅绑定 Bearer Token；当前实现会记录目标 URL，URL 本身含密钥的 Webhook 应使用受控中转。
- `revision.txt` 仅保存原始源码 SHA，供 AIOps 从归档根目录读取。模板的 `build-manifest.json` 为 schema `1.1`，在配置校验通过后的结束处理写出。除已有字段外，`gitops.promotions` 记录成功完成的目标、分支、清单路径、摘要和 dry-run 标记。后续目标失败或审批取消时，清单仍可保留前序目标和终态。模板记录 `image.registryVerified`，`push: false` 的本机构建结果不可用于交付。GitOps 提交 SHA 和 Argo CD 健康状态仍需在外部系统核对。
- `naiopsNotify` 给请求加 `X-Naiops-Delivery` 头。接收端需要自行判重并核对每个目标的发送结果。模板配置加载之前的失败无法使用项目 YAML 中的通知配置。

### AIOps 读取 Jenkins 构建回执

[完整示例](../examples/Jenkinsfile.full-cd) 在 Registry 校验成功后生成 `image.json`，通过 `naiopsArchive` 将它和 `revision.txt` 一并归档到 Jenkins 构建的产物根目录。AIOps 按指定构建号读取这两个文件，校验 `image.json.revision` 与 `revision.txt` 相同，再读取 `containers` 数组中容器名和 `仓库@sha256:…` 的对应关系。

示例以本次检出的源码 SHA 作为构建版本，容器名沿用部署清单。GitOps 提交和实际部署状态由发布流程单独核对。
