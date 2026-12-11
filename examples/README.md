# Jenkinsfile 示例

在 Jenkins Folder 注册名为 `naiops` 的共享库，配置可访问业务 Git 的 **Pipeline script from SCM** 或 **Multibranch Pipeline**。从下面选一份 Jenkinsfile 放到业务仓库根目录。带 `.template` 或 `.full-cd` 后缀的文件复制后改名为 `Jenkinsfile`，也可在 Jenkins 的 Script Path 指向它。完整 CI/CD 示例需要 Multibranch。

## 基础 CI（npm，v0.1.0）

- 使用 [Jenkinsfile](Jenkinsfile)。共享库必须允许显式加载 `naiops@v0.1.0`。准备带 Git、Node.js、npm 和 POSIX Shell 的 Unix Agent。请把该示例的 `agent any` 改为有这些工具的标签，或确保所有可分配的 Agent 都满足要求。
- 业务仓库应有 npm 锁文件，`package.json` 提供 `test` 和 `build` 脚本。示例期待 `npm run build` 写入 `dist/`，其他输出目录请修改 `artifacts`。
- 成功后查看 Jenkins 归档的构建产物和 `revision.txt`。后者是一行 40 位小写 Git SHA-1，与这次 Job 检出的提交一致。

## YAML 模板（npm，未发布版）

- 复制 [Jenkinsfile.template](Jenkinsfile.template) 和 [pipeline.yaml](pipeline.yaml)，后者在业务仓库放到 `.naiops/pipeline.yaml`。在 Jenkins 将库默认版本设为包含新步骤的 SCM 引用，把 `linux-node` 改为同等工具齐全的实际 Agent 标签。
- 安装 Pipeline Utility Steps（`readYaml`）。项目需满足基础 CI 的 npm、锁文件、脚本和产物要求。成功后额外查看 `build-manifest.json` 的 `service`、`scm.revision` 和 `artifacts.pattern`。
- [配置参考](../docs/configuration.md) 提供 Maven、Gradle、Yarn、Go 和 Kubernetes 用法，以及模板目前实际读取的配置键。

## 完整 CI/CD（Maven，未发布版）

1. 复制 [Jenkinsfile.full-cd](Jenkinsfile.full-cd) 到有 `pom.xml` 的 Maven 项目，由 Multibranch Pipeline 加载。将 `linux-maven` 换成具备 Shell、Git、JDK、Maven（或可执行的 Maven Wrapper）与 Trivy 的 Agent 标签。Jenkins 还需安装 JUnit 插件。示例针对单模块 JAR，按实际产物调整 `target/*.jar`，按实际项目调整测试报告路径。
2. 首次构建保持 `PUBLISH_IMAGE=false` 和 `APPLY_GITOPS=false`。检查 Jenkins Tests、JAR、文件系统扫描报告和构建清单。测试失败时也会尝试收集 Maven Surefire/Failsafe XML。构建成功却缺少 XML 时，示例会失败。若该项目没有启用 JUnit 输出，可移除 `junitReports`。
3. 验证镜像时，使用有 Docker daemon、Registry 登录、Crane、Trivy 和 Syft 的隔离 Agent。项目需提供 `Dockerfile`。同步替换 `IMAGE_REPOSITORY` 与 `releasePolicy()` 中的镜像仓库为测试 Registry。用专用于受信任分支的发布作业，在 `main` 构建打开 `PUBLISH_IMAGE`，查看 Registry 中的摘要、镜像扫描报告和 SBOM。镜像会先推到测试仓库，再按摘要扫描。
4. 同次构建还会按 `APPLY_GITOPS` 决定是否推送 GitOps。在测试 GitOps 仓库的目标分支按示例路径准备 [gitops-values.yaml](gitops-values.yaml)，将实际 HTTPS 地址同时写入步骤与 `releasePolicy()`，把测试 Repo 的 Jenkins **Username with password** 凭据 ID 填入发布策略。令牌可放在 password 中，dry-run 使用仓库读权限即可。保持 `APPLY_GITOPS=false`，查看 dry-run 日志或已有相同摘要时的跳过日志，并核对目标分支提交。开启 `APPLY_GITOPS` 前在策略中配置实际发布审批组和写凭据，审批后核对 GitOps 提交里的摘要与源码 SHA。
5. 如需通知，在受控的 Job/Folder 环境注入 `AIOPS_WEBHOOK_URL`，Agent 准备 `curl`，检查接收端是否收到本次构建状态。Webhook URL 含密钥时应先核对 [通知边界](../docs/configuration.md#凭据与回执)。

接入 AIOps 时，把归档阶段的 `web` 改成部署清单中实际的容器名。在同一个成功构建中打开 Jenkins 归档根目录的 `revision.txt` 和 `image.json`。核对 `image.json.revision` 与 `revision.txt` 一致，且 `containers[].image` 是本次 Registry 核验通过的 `仓库@sha256:…`。关闭 `PUBLISH_IMAGE` 时，示例仍归档 JAR 和源码版本，且不会生成 `image.json`。

`branch 'main'` 是示例里的运行条件。发布凭据、Registry 登录和可写 Docker daemon 应只对受信任的发布作业开放。共享库在每次推送后从 Registry 核对摘要，晋级前再验证不可变引用。GitOps 提交之后在 Argo CD 单独检查同步结果、健康状态与应用使用的镜像摘要。
