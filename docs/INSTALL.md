# GoStar 0.6.14

[中文使用说明、功能与算例](../README.zh-CN.md) · [English user guide and test cases](../README.md)

## 安装与连接

1. 在 Linux 上启动 STAR-CCM+ 2406.0001（19.04.009-R8，Java 21）。
2. 解压 `GoStar-0.6.14.zip`。打开 **工具 → 插件 → 已下载 → 添加插件**，选择 `plugin/GoStar-0.6.14.nbm`。在签名提示中点击 **Continue**，完成安装后重启 STAR。
3. 打开 SIM，从 **工具 → GoStar** 连接目标仿真。在 **设置** 中填写服务商、API 地址、模型 ID 和密钥，点击 **检查连接**。切换模型时，在此处更换模型 ID。
4. 使用本机 STAR 帮助时，安装 Python 3.10 或更高版本，在 **仿真 ⋯ → 资料目录** 中选择解压后的 `runtime/`。自定义安装路径可用 `STARCCM_HOME` 指定；使用其他语言的帮助时，可将 `GOSTAR_HELP_ROOT` 指向对应的 `doc/<语言>/online/STARCCMP` 目录。
5. 选择 **自动执行**、**先预览** 或 **只问答**，输入要求，按 **Ctrl+Enter** 发送。修改保存在所选 SIM 中。点击 **任务报告** 可查看参数、结果和恢复副本路径。

## Install and connect

1. Start STAR-CCM+ 2406.0001 (19.04.009-R8, Java 21) on Linux.
2. Extract `GoStar-0.6.14.zip`. Open **Tools → Plugins → Downloaded → Add Plugins** and select `plugin/GoStar-0.6.14.nbm`. Choose **Continue** at the signature prompt, finish installing and restart STAR.
3. Open a SIM and connect it through **Tools → GoStar**. In **Settings**, enter the provider, API endpoint, model ID and key, then select **Check connection**. Change the model ID here to switch models.
4. To search the installed STAR help, install Python 3.10 or later and select the extracted `runtime/` folder under **Simulation ⋯ → Library directory**. Set `STARCCM_HOME` for a custom STAR installation, or point `GOSTAR_HELP_ROOT` at the appropriate `doc/<language>/online/STARCCMP` directory.
5. Choose automatic execution, preview or question-only mode. Enter the task and press **Ctrl+Enter**. Changes are saved to the selected SIM. Open **Task report** to see parameter values, results and recovery file paths.
