# 发布签名与升级

从 1.0.0 起，正式 APK 使用固定的发布密钥。密钥、密码和客户备份不得提交到公开仓库。

## 旧测试版迁移

0.11.x 测试 APK 使用 GitHub 临时调试密钥签名。Android 要求包名与签名证书同时一致才能覆盖安装；仅提高版本号无法解决证书变化。因此从旧测试版升级到 1.0.0 时，需要先在旧版导出备份，核对备份文件，再卸载旧版并安装正式 APK，最后在新版导入备份。卸载会删除旧版应用私有数据；备份应包含录音。百炼 API Key 不随备份导出，需要重新填写。

从 1.0.0 往后，只要保留同一包名 `com.customerrecorder`、提高 `versionCode` 并使用同一发布密钥签名，就可以直接覆盖升级。

1.0.0 发布证书 SHA-256：`dd0a0d7bc1101eb500088400baae53fbcf42316892f9a05a26f795f9a354dac1`。APK SHA-256：`7ccffbf61df29b1da42c34b39714bcae3dcd390f993a0ee55f9a42c3c4d217ab`。

## 本地发布构建

设置 `CUSTOMERRECORDER_KEYSTORE`、`CUSTOMERRECORDER_STORE_PASSWORD`、`CUSTOMERRECORDER_KEY_ALIAS`、`CUSTOMERRECORDER_KEY_PASSWORD` 环境变量后运行 `gradle :app:assembleRelease`。构建完成后用 Android SDK 的 `apksigner verify --print-certs` 核对签名证书指纹，并与前一个正式版本比较。

公开 GitHub Actions 的常规工作流只编译和检查调试包，不自动发布调试包。正式 APK 必须经固定发布密钥签名后单独发布；任何新机器要先安全取得该密钥。丢失发布密钥将阻断同包名覆盖升级。

发布附件时，先把本地已签名 APK 分成单个小于 GitHub 100 MB 限制的 `apk.part.00` 等文件，暂存到独立的临时 `assets/*` 分支。创建对应 Release 后，运行 `Publish signed APK` 工作流，输入发布标签、临时分支、文件名、完整 APK 的 SHA-256 和 versionCode。工作流重组 APK，核对哈希、包名、版本号和上述固定签名证书，再上传到 Release。确认附件可下载后删除临时分支。不要把密钥或密码放进分支。
