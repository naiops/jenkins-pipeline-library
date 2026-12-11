# 功能差距与路线图

当前源码已经覆盖检出、五种构建工具、Trivy、容器镜像、SBOM/签名、归档、审批、GitOps 写回与 Webhook。发布范围以 [README 的版本表](../README.md#版本和接入) 为准。

## P0 · 开放生产接入前

| 实现项 | 当前差距 | 验收条件 |
| --- | --- | --- |
| 配置契约与启动参数 | [模板](../vars/naiopsCiPipeline.groovy) 在检出前读顶层启动参数，默认配置却将同名字段放在 `pipeline.*`；`checkout.*`、并发与保留策略仍待统一。已拒绝非映射段、误写布尔值和缺少镜像推送的 GitOps/供应链组合。 [加载器](../src/io/naiops/config/ConfigLoader.groovy) 的环境后备也未有真实 Jenkins 验收。 | 明确启动参数与项目配置各自的来源，拒绝未知键、误写布尔值及跨阶段无效组合。覆盖缺配置文件、列表替换、错误字段路径和已有调用的迁移。 |
| 受信任的发布与凭据边界 | 已实现 Job 侧发布策略，按来源分支和目标授权。GitOps 写入使用受控凭据和审批，未经授权的分支只运行 CI。真实 Jenkins 作业还需验证凭据、Agent 与分支隔离。 | 发布目标和凭据范围由受信任的 Job/Folder 配置约束。PR 和普通分支只执行授权的 CI；缺少生产审批人与必要凭据时，在任何生产写入前失败。验证 HTTPS、SSH、Registry 的授权成功和权限拒绝。 |
| Registry 摘要与镜像门禁 | [镜像脚本](../resources/io/naiops/scripts/image-build.sh) 分别获取构建或推送返回的摘要。推送后通过 Crane 校验标签与不可变引用，签名和 GitOps 再核验。后续仍需部署侧镜像验签与持续集成环境验收。 | 以 Registry 实际 manifest 或 index digest 为准。在同一摘要上完成镜像扫描、SBOM 和验签后再晋级；本地构建结果不得被当成可部署摘要。先定一个受维护的主推构建器并打通专用 Registry。 |
| 最终状态与证据 | 最终清单已移到结束处理，记录已完成的晋级目标。配置 JUnit 后会发布已生成的 XML，Trivy 非零退出也会尝试归档。GitOps 提交 SHA、Argo CD 状态及审批拒绝与超时的细粒度分类仍待补齐。 | 成功、失败、超时、拒绝和取消在 Jenkins、归档与 AIOps 回执中语义一致。保留失败时已生成的测试或扫描报告。最终回执关联源码、镜像摘要、审批、GitOps 提交与通知投递，兼容现有 `revision.txt` 消费方。 |
| 真实 Jenkins 验收与发版 | [现有 CI](../.github/workflows/verify.yml) 用替身验证 Groovy 契约，Shell 脚本用工具替身和本地 Git fixture；未覆盖真实 Jenkins 执行行为。 | 在专用 Jenkins 跑通基础 CI、实际发布版本的 YAML 模板、失败分支和测试 Registry/GitOps 全链路。记录 Jenkins/插件/Agent 版本，并用同一引用复验两个消费入口后才挂稳定标签。 |

## P1 · 成功交付一条链路后扩展

| 实现项 | 验收条件 |
| --- | --- |
| 覆盖率和报告 | JUnit 已接受项目报告路径。后续接入覆盖率报告和阈值，先覆盖实际使用的 Maven/npm。 |
| 产物发布和依赖源 | 按项目需求接入 Maven 或 npm 的制品仓库与托管配置，记录版本和校验值，验证重复发布的策略及权限。 |
| GitOps 结构化更新与部署回执 | 仅改指定 YAML 字段，同环境并发晋级有明确策略，GitOps 提交 SHA 可追到 Argo CD 同步、健康结果和上一可用版本。按组织策略支持变更 PR 或受控分支提交。 |
| Kubernetes Agent 与构建目录 | 给每个支持的工具明确容器、工作目录和产物根路径。先覆盖常用的 Maven/npm，随后按真实需求增加 Go、多模块与缓存。 |

## P2 · 有业务需求再排期

pnpm、Python、.NET、构建矩阵、跨架构镜像和预览环境。每项先确认首个消费项目、所需插件和具体接入示例。发布健康与回滚优先基于已有 Argo CD 交付入口，证据统一汇入 AIOps。
