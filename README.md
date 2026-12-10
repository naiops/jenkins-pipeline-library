# naiops Jenkins Pipeline Library

用同一套步骤检出业务代码、执行测试和构建、归档已验证的产物。项目自己的 Jenkinsfile 决定阶段顺序、执行节点与产物路径。

## 在项目中使用

将本库以名称 `naiops` 登记到项目已有 Jenkins Folder 的共享库配置，Git 地址为 https://github.com/naiops/jenkins-pipeline-library.git ，版本选择 `v0.1.0`。业务 Job 使用自己的 SCM 与拉取凭据。示例见 [Jenkinsfile](examples/Jenkinsfile)。

| 步骤 | 输入与结果 |
| --- | --- |
| `naiopsCheckout()` | 复用 Job 的 SCM，返回本次检出的完整 Git SHA-1 |
| `naiopsBuild('npm')` | 在当前目录执行所选工具的测试与构建，任何一步失败都停止 |
| `naiopsArchive(revision: sha, artifacts: 'dist/**')` | 要求产物存在，保留 Jenkins 指纹，在同次构建归档根目录生成 AIOps 可读取的 revision.txt |

支持 Unix Jenkins 节点。Maven 优先用应用的 mvnw，否则使用节点上的 mvn；Gradle 使用应用的 gradlew。Node 项目提供锁文件、test 与 build 脚本，节点预装对应 Node/npm 或 Yarn 版本。Yarn 1 使用 frozen-lockfile，较新版使用 immutable。多模块项目在 Jenkinsfile 的 dir 块内构建，回工作区根目录按实际相对路径归档。请限定产物路径，避免归档源码、凭据或整个工作区。

首版覆盖 CI。镜像仓库、GitOps 提交和 Argo CD 发布继续由项目已授权的工作流阶段处理。revision.txt 记录源码版本，不能充当镜像摘要或部署成功回执。

## 验证

执行 `sh tests/build.sh` 检查工具命令选择、失败传播与未知类型处理。真实 Jenkins 使用示例需配置 Pipeline、Git 和 Shared Groovy Libraries 插件以及相应构建节点。

提交和 Pull Request 会自动运行两组回归。第二组使用 Groovy 调用实际的共享步骤，检查 SCM 提交号、空产物处理和 revision.txt 的内容与归档顺序。可在仓库根目录执行 `groovy tests/steps.groovy` 重现。它覆盖步骤契约；Jenkins 插件兼容性仍需在对应实例做冒烟验证。
