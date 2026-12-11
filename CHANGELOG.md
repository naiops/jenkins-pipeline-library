# Changelog

## [Unreleased]

### Added
- 受控 Jenkins Job 的发布策略限制源分支、镜像仓库、GitOps 目标、凭据、签名和审批。
- `naiopsVerifyImage` 从 Registry 核对镜像摘要，推送后核验标签和不可变引用，签名和 GitOps 再核验不可变引用。
- 构建步骤支持 `junitReports`。普通构建失败仍尝试收集已有 XML，并保留构建失败原因。
- 模板在结束阶段归档最终清单，记录最终构建状态、审批和已完成的 GitOps 目标。
- `src/io/naiops/` 核心层：`ConfigLoader`（多层配置合并）、`ConfigValidator`（入参与安全边界校验）、`BuildContext`（`build-manifest.json` v1.1 导出，含供应链与审批记录）、`Logger`（日志脱敏）、`ErrorClassifier`（AIOps 故障分类）。
- 新增 7 个生产步骤与 Jenkins UI `.txt` 文档：`naiopsQualityGate`、`naiopsImageBuild`、`naiopsSupplyChain`（Syft SBOM + Cosign 签名）、`naiopsApprove`（人工审批门禁）、`naiopsGitOpsPromote`、`naiopsNotify`、`naiopsCiPipeline`（支持 `label`/`kubernetes` 双 Agent 模式与多环境审批晋级）。
- 新增 `resources/io/naiops/` 资产：全局默认配置 `defaults/config.yaml`、Trivy 扫描脚本、Kaniko/Docker/BuildKit 镜像构建脚本、Syft/Cosign 供应链脚本、幂等 GitOps 晋级脚本、Kubernetes Agent Pod 模板。
- 新增 `build.gradle`、`config/codenarc/codenarc.groovy`、`tests/scripts.sh` 及完整示例配置。

### Changed
- 检出后预校验配置结构、布尔选项和镜像发布前置条件；GitOps 和供应链需要开启镜像推送。
- Trivy 返回非零退出码时仍尝试归档已生成的报告；模板遵守 `archive.manifest: false`。
- `naiopsCheckout`、`naiopsBuild`、`naiopsArchive` 在保持 `v0.1.0` 100% 兼容的前提下，增强超时/重试、Go 构建支持、敏感文件归档拦截与 `build-manifest.json` 导出。

### Fixed
- 修复 Jenkins Groovy 沙盒中配置合并和构建清单归档被集合构造器拦截的问题。

## [0.1.0] - 2026-12-11
- 初始版本：提供 `naiopsCheckout`、`naiopsBuild`、`naiopsArchive` 与基础回归测试。
