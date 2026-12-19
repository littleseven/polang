# Polang Camera 拆分设计

> 日期：2026-12-19  
> 状态：已获用户确认  
> 目标仓库：`littleseven/polang-camera`（GitHub 私有）  
> 本地路径：`/Users/guoshuai/AndroidStudioProjects/polang-camera`

## 1. 目标与边界

将 PoLang 现有双端相机拆为独立项目 **Polang Camera**。新仓库使用全新 Git 历史，不包含 PoLang 的相册整理、账号、服务端、Agent 平台及无关历史。

新仓库保留相机现有用户能力：CameraX/AVFoundation 预览、拍照、实时美颜、滤镜、人脸检测、专业控制、语音入口、权限与异常降级、已有测试和必要设计资源。独立 App 以相机页作为首页，不依赖 PoLang 主工程才能编译。

PoLang 在专用分支 `chore/camera-separation` 中删除双端相机页面、路由、头像拍摄入口、相机设置、不再使用的权限和测试；编辑器、标签扫描及其他功能仍需的共享代码必须保留。

## 2. 新仓库结构

- `androidApp/`：独立 Android App、相机功能与相机测试。
- `engines/beauty-api/`、`engines/beauty-engine/`、`engines/mnn-core/`：相机实际使用的美颜与推理模块。
- `engines/sentencepiece/` 和语音所需运行库：仅在实际语音依赖需要时纳入。
- `iosApp/`：独立 SwiftUI App、相机与 Metal 美颜代码、必要 framework 和测试。
- `gradle/`、构建脚本、模块文档：只保留新项目实际使用的内容。
- 不包含 `server/`、PoLang 凭据、签名、聊天历史、用户数据、模型缓存或构建产物。

共享代码按编译依赖纳入，可以保留原包名以减少无意义改写。不得为了移动文件而把 PoLang 整个 `shared` Agent 编排层复制到新项目。

## 3. Git 与发布策略

- 新仓库从 PoLang 当前 `main` 的受控快照创建，不读取或携带主工作区未提交文件。
- 新仓库只有一个初始提交，不继承 PoLang 历史。
- GitHub 使用已登录的 `littleseven` 账号创建私有仓库并推送 `main`。
- 上传前扫描待提交路径的敏感文件、凭据模式、大文件和许可证；发现风险则停止上传，不通过删除历史掩盖问题。
- 不自动公开仓库，不配置发布密钥，不创建 GitHub Release。

## 4. PoLang 删除策略

先建立可编译的新项目，再删除 PoLang 相机功能。删除范围包括：

- Android `features/camera/`、相机专用测试、相机路由和入口。
- iOS `Features/Camera/`、相机路由、头像拍摄入口和相机专用设置。
- 双端不再使用的相机/录音权限、设置项、文案和资源。
- `AvatarCaptureController` 及调用链；人物头像能力若仍需拍摄入口，应改为调用系统相机或明确裁剪，不得留下无响应按钮。

保留其他功能使用的 `beauty-api`、`beauty-engine`、MNN、共享设计及推理代码。只有证明全仓无引用后才允许进一步删除。

## 5. 验证与交付

新仓库：

- Android 单元测试与 `assembleDebug` 通过。
- iOS 测试目标编译通过；可用设备存在时安装并验证相机预览、拍照、美颜和权限。
- 主页面无 PoLang 相册/Chat 入口，冷启动不访问无关服务。
- 待提交内容无用户数据、密钥和构建产物。

PoLang：

- Android 全量单测与 `assembleDebug` 通过。
- shared JVM 测试通过。
- iOS 真机目标免签名构建通过；既有分支问题单独报告，不混入相机拆分修复。
- 双端不再暴露相机入口，相册、人物、编辑、整理和 Chat 主路径无回归。

所有变更保留在分支和新仓库中，不自动合并 PoLang `main`。完成后报告提交、GitHub 私有地址、验证结果和未解决项。
