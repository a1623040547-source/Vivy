# 本机更新签名的首次授权

仅用于受控的个人开发安装。轮换将使本机成为后续更新的签发者。先核对来源、包名、实际安装版本、证书和所有者。历史开发密钥曾公开，不能代替身份验证。若不能确认当前运行的应用、电脑与设备可信，或没有可验证的用户数据恢复方案，请停止轮换。不要给远程请求或模型代签。

在可信原签发电脑上使用已获授权的本地 USB 调试连接。确认 adb 只指向指定设备，复用原本机开发签名库，私钥留在原处。需要 JDK 17+、项目使用的 apksig.jar 和 Android platform-tools。用实际设备序列号、已有签发库路径和已安装版本号设置下列环境变量。口令只在签发端的交互控制台输入。签发工具假设库为 PKCS12、别名 vivy、密钥口令与库一致。

```sh
set -eu
out=$(mktemp -d)
jar="$VIVY_COMPILER_INPUTS/apksig.jar"
javac -cp "$jar" -d "$out" android/compiler/Enrollment.java services/signing/Issuer.java
adb -s "$ANDROID_SERIAL" reverse --no-rebind tcp:38741 tcp:38741
trap 'adb -s "$ANDROID_SERIAL" reverse --remove tcp:38741' EXIT
java -cp "$out:$jar" Issuer "$ISSUER_STORE" "$INSTALLED_VERSION"
```

在手机空闲会话输入 `/build sign`，点击连接。核对两端的 20 位十六进制配对码，再在手机确认。签发端核准本次授权时，在控制台输入 APPROVE、空格和手机显示的配对码。任一端不符请取消。请求仅含包、版本、公钥证书、随机挑战和持钥证明。一次性控制台退出后即可断开连接。无需复制证书文件或在手机端装辅助应用。

用 `/build status` 查看状态，再用 `/build export` 导出下一版本。首次安装前仍是原证书。取消安装可在原版本重试。安装后设备证书成为当前签名，应用会验证两代证书历史。授权证明只允许从批准的基线版本首次转换。Android 原生 lineage 本身不限制包名、设备或有效期，不能把应用内的约束当作系统保证。设备密钥丢失时应停止签出，禁止重置数据或假定旧签发者可以直接覆盖。此流程不包含密钥备份、远程找回或硬件认证。

Vivy 通过 AndroidX 声明了签名级权限 `app.vivy.android.dev.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`。实际安装要求原证书的轮换能力允许继承已安装数据和签名权限。禁止共享 UID、认证和回滚继承。签名权限继承不是单项白名单，意味着旧签名在相关签名权限判定中仍可能受信。原签名曾泄露，因此需要在授权前单独评估这一风险。此过程不修改系统安全设置。
