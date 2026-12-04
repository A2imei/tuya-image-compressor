# 贡献

欢迎提 Issue 或 Pull Request。

## 提交前

- 不要提交 `local.properties`、`build/`、`.gradle/`、`*.apk`、`*.aab`
- 不要提交任何 `*.jks`、`*.keystore`、签名密码
- 不要提交 `app/src/main/jniLibs/` 下的 `.so`，构建时会由 `cargoBuild` 生成
- 改动 Rust 核心时，同时确认 `arm64-v8a` 能编译通过

## PR

- 一个 PR 只做一件事
- 说明复现步骤、设备/系统版本、前后对比
- UI 改动附截图
- 不直接向 `main` 推送，统一走 PR
