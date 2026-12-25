# 本机更新签名的首次授权

轮换前需独立核实安装包来源、包名、版本、证书及所有者，并验证数据恢复方案。历史开发签名曾公开，配对码与证书不能单独证明身份。只在受控网络上为已核验的设备启动一次签发。不要向公网开放签发工具。

构建引导版时将 VIVY_ISSUER_URL 指向可信 HTTPS 地址，末尾带 /。默认验证系统信任链及主机名。自有测试端可用 VIVY_ISSUER_CERT 指定独立的 TLS 公开证书作为本连接唯一信任根。APK 仅包含地址与可选公开证书，未配置时不开放配对。签发进程仅监听 127.0.0.1:38741，由受控网络提供可达性。Android 模拟器可直接用 https://10.0.2.2:38741/，证书须有相应 IP SAN。未部署生产网络。

签发端使用 JDK 17+、项目 apksig.jar、原签发库（PKCS12，别名 vivy）及独立的 HTTPS 身份库。两个库均留在受控电脑，分别在控制台输入口令。

```sh
out=$(mktemp -d)
jar="$VIVY_COMPILER_INPUTS/apksig.jar"
javac -cp "$jar" -d "$out" android/compiler/Enrollment.java services/signing/Issuer.java
java -cp "$out:$jar" Issuer "$ISSUER_STORE" "$INSTALLED_VERSION" "$TLS_STORE"
```

在手机空闲会话输入 `/build sign` 并连接。两端核对 20 位十六进制配对码。手机确认后发送持钥证明。签发者独立确认设备和所有者后输入 APPROVE、空格和手机显示的码。单会话最多三分钟，失败或取消后重新启动签发端。授权落盘后可以关闭签发端。用 `/build` 编译，Android 确认安装后才切换证书。后续签出无需联系签发端，系统安装确认仍然适用。

仅允许继承安装数据。Gradle 和本机编译产物均不应声明或请求 AndroidX 动态接收器兼容权限。新依赖需要动态注册时重新检查低版本行为。v3 证书链本身不限制包名或版本，Vivy 额外校验会话、包名、版本和证书。持钥证明不等于硬件认证。轮换后旧签名不能直接更新本机，卸载、清数据或丢失设备密钥可能永久失去原地更新能力。此流程不提供找回或跨设备恢复。
