# naiops Jenkins Pipeline Library

把检出、测试与构建、产物归档、容器交付和构建回执复用到多个 Jenkins 项目。可以用 `naiopsCiPipeline` 加项目 YAML 接入标准 CI，也可以把单个步骤嵌入已有 Jenkinsfile。

## 版本和接入

| 版本 | 可用入口 |
| --- | --- |
| `v0.1.0` | `naiopsCheckout()`、`naiopsBuild('npm')`、`naiopsArchive(...)`。使用 [基础 CI 示例](examples/Jenkinsfile)。 |
| 工作区中的未发布版本 | 模板、Go 构建、质量门禁、镜像、供应链、审批、GitOps 和通知。先把包含这些代码的提交发布到 Jenkins 可读取的 SCM，再将该提交 SHA 或版本标签设为库默认版本。 |

1. 在 Jenkins Folder 的配置页添加 Pipeline Library，名称填 `naiops`，检索方式选 **Modern SCM → Git**，填共享库仓库地址和只读 SCM 凭据。生产默认版本锁定到已验收的发布标签或提交。
2. 创建 **Pipeline script from SCM** 或 **Multibranch Pipeline**，指向业务仓库。库的检出和业务代码的检出是两份 SCM 配置。项目使用 Job SCM 检出的 Git SHA 作为后续产物关联标识。
3. 选择示例。用未发布版试用标准 CI 时，把 [Jenkinsfile.template](examples/Jenkinsfile.template) 复制到业务仓库根目录并命名为 `Jenkinsfile`，再把 [pipeline.yaml](examples/pipeline.yaml) 复制到同一个仓库的 `.naiops/pipeline.yaml`。按实际项目调整 Agent 标签、服务名和产物路径。

```groovy
@Library('naiops') _

naiopsCiPipeline(
    configFile: '.naiops/pipeline.yaml',
    agentLabel: 'linux-node',
    timeoutMinutes: 30
)
```

`@Library('naiops')` 使用 Jenkins 中配置的默认版本。选择基础示例时，如要在 Jenkinsfile 使用显式的 `@v0.1.0` 后缀，库配置应允许覆盖默认版本。官方文档说明了 Folder 作用域、默认版本及加载方式。[Jenkins Shared Libraries](https://www.jenkins.io/doc/book/pipeline/shared-libraries/)

## 选一个示例

| 场景 | 入口 | 成功后检查 |
| --- | --- | --- |
| 现有 npm 项目接入已发布版 | [基础 CI](examples/Jenkinsfile) | `dist/**` 和归档根目录的 `revision.txt` |
| 新服务使用 YAML 模板 | [模板 Jenkinsfile](examples/Jenkinsfile.template) + [项目配置](examples/pipeline.yaml) | 业务产物、`revision.txt`、含最终状态的 `build-manifest.json` |
| Maven 服务按步骤编排 CI/CD | [完整 Jenkinsfile](examples/Jenkinsfile.full-cd) + [GitOps values](examples/gitops-values.yaml) | JUnit、JAR、Trivy；镜像核验通过后归档 `image.json`，GitOps 可先 dry-run。 |

见 [示例使用说明](examples/README.md) 的插件、Agent 工具、凭据及预期结果。

## 步骤索引

| 入口 | 用途 |
| --- | --- |
| [`naiopsCheckout`](vars/naiopsCheckout.txt) | 复用 Job SCM，返回 Git SHA 或检出元数据 |
| [`naiopsBuild`](vars/naiopsBuild.txt) | 标准测试与构建，支持 Maven、Gradle、npm、Yarn、Go |
| [`naiopsArchive`](vars/naiopsArchive.txt) | 归档业务产物与 `revision.txt`，可附构建清单 |
| [`naiopsQualityGate`](vars/naiopsQualityGate.txt) | Trivy 扫描，可等待已提交的 SonarQube 分析 |
| [`naiopsImageBuild`](vars/naiopsImageBuild.txt) | 通过 Kaniko、Docker 或 Docker Buildx 构建镜像 |
| [`naiopsVerifyImage`](vars/naiopsVerifyImage.txt) | 从 Registry 核验标签和不可变摘要 |
| [`naiopsSupplyChain`](vars/naiopsSupplyChain.txt) | 按镜像摘要生成 SBOM 或执行 Cosign 签名 |
| [`naiopsApprove`](vars/naiopsApprove.txt) | Jenkins 人工审批，支持审批人和等待时限 |
| [`naiopsGitOpsPromote`](vars/naiopsGitOpsPromote.txt) | 把镜像摘要和源码版本写入 GitOps 仓库 |
| [`naiopsNotify`](vars/naiopsNotify.txt) | 向 AIOps、飞书、钉钉或 Slack 发送 Webhook |
| [`naiopsCiPipeline`](vars/naiopsCiPipeline.txt) | 编排以上阶段，返回构建上下文 |

生产接入前请查看 [配置与运行行为](docs/configuration.md)，其中列出了实际生效的参数、产物字段和发布权限。镜像推送、签名、GitOps 与认证通知由可信 Jenkins Job 的发布策略授权。后续工作见 [路线图](docs/roadmap.md)。

## 维护与验证

`vars/` 存放公开步骤及 Jenkins 内置帮助，`src/` 存放配置和运行上下文，`resources/` 存放默认值、Agent 模板和执行脚本。

仓库 [CI](.github/workflows/verify.yml) 运行 Shell 静态检查、脚本测试及 Groovy 契约检查。Groovy 契约检查通过替身调用 Jenkins 步骤。Registry、GitOps 服务、Jenkins CPS 及插件兼容性需要在专用 Jenkins 作业单独验收。

```sh
sh tests/build.sh
sh tests/scripts.sh
groovy -cp src:test/stubs tests/steps.groovy
```
