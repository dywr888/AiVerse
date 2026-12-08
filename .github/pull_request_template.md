<!--
PR 流程：改动 → CI 编译 + 单测通过 → 真机验证 → 在本 PR 评论贴结果并勾选清单 → 合并。
编译或单测没过的，直接在本分支修好再 push，不要在红灯状态下请求合并，也不用重开 PR。
-->

## 改动

<!-- 一句话说清改了什么、为什么改。关联 issue 写 Fixes #123，合并时自动关闭。 -->

- 

## 一、编译与单测（CI：PR 检查）

红线，没过不进下一步。

- [ ] `Build universal debug` 通过
- [ ] `Unit tests` 通过
- [ ] `Gate (build + tests)` 放行

> 失败怎么处理：点进失败 job 看日志定位 → 在本分支修复 → `push`，CI 会自动重跑（同 PR 新提交会取消上一轮）。
> 单测失败若报 `MavenArtifactFetcher` / `classMethod FAILED`，是 Robolectric 下载抖动，CI 已自动重试一次；仍红才算真回归。
> 纯文档 / 前端资源改动（`**.md`、`docs-site/**`、图片等）会被 `paths-ignore` 跳过，这三项勾「不适用」。

## 二、真机验证（编译与单测都绿了再做）

**APK 怎么拿**（不用本地构建）：

1. 在本 PR 的 `Checks` 里点开 **`PR 检查 / Build universal debug`** 这一条，确认编译通过；
2. 它跑完后会自动再跑一条 **`签名 debug 产物 / Sign universal debug`**（用正式版同一套密钥重签，约 1 分钟），等这条也绿；
3. 进 **`签名 debug 产物`** 这次 run 的 **Summary → Artifacts**，下载 **`app-universal-debug`**（zip，解压即 `app-universal-debug.apk`）；
4. 要核对证书就下同一次 run 的 `apk-signature-info`（`apksigner verify --print-certs` 的完整输出）；
5. 装到手机上（包名 `com.aiverse.debug`，与正式版共存；用的是正式版同一套签名，可覆盖安装上一次的 debug 包）；
6. 产物只保留 7 天，每次 push 会重跑并生成新的 run，**取最新那次**，旧 run 会被自动取消。

> 别从 `PR 检查` 那次 run 里下 `app-universal-debug`：那是重签前的原始包，来自 fork 的 PR 只有 runner 临时的 debug 证书（每次 run 都变，覆盖安装会报签名不一致），部分签名工具还会显示「未签名」。

> 单测失败时同样在 Artifacts 里下 `unit-test-reports`，含 XML/HTML 报告，可直接看完整异常栈。

- 设备 / 系统：
- 安装包：`app-universal-debug.apk`（取自上面 Actions 的 Artifacts）· 或本地构建
- 验证步骤：

  1. 
  2. 

- 实际结果：

## 三、收口

- [ ] 真机验证结果已在本 PR 评论贴出（步骤 + 实际表现，必要时附截图 / 录屏）
- [ ] 上面两个阶段的清单已勾选
- [ ] 涉及界面的改动附了前后对比截图
- [ ] 涉及插件宿主 / SDK 的改动，`host.d.ts` 与文档已同步
- [ ] 需要公告的改动已补 `docs-site/release-notes/`（纯内部重构、依赖升级可不补）

## 影响面与回滚

<!-- 影响哪些模块 / 用户场景；出问题时怎么回滚（改回去、开关关掉、数据是否兼容）。 -->
