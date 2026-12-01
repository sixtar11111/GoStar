# GoStar 0.6.4 · CFD validation / 仿真验证

Tests used an installed GoStar NBM in STAR-CCM+ 2406.0001 (19.04.009-R8), Linux and Java 21. The test driver sent Chinese instructions through the panel, selected `deepseek-v4.1-flash` on the user's compatible API endpoint, and disabled optional external document retrieval. The plugin read its CFD skill from the installed module. Each run had a private STAR profile and a copy of its input. A separate STAR process reopened saved results to read mesh cells, monitor histories, forces, wall y⁺ and boundary flow rates.

## 完整飞翼

从空白 SIM 导入一个翼展 1.2 m 的完整飞翼 STEP。海平面、Mach 0.15、零迎角、参考面积 0.27 m²。Flash 调用原生接口建立全模外流、自由来流边界、稳态理想气体 SA、翼面棱柱层、升阻力报告和监视器。独立读回为 669,281 个体单元。使用者给定的粗网格采用 8 层棱柱、首层全厚 0.12 mm。

| 实际迭代 | Cᴅ | Cʟ | 连续性残差 | 翼面面积平均 y⁺ |
|---:|---:|---:|---:|---:|
| 75 | 0.0158950 | −0.00029705 | 1.37 × 10⁻³ | 9.91 |
| 400 | 0.0161940 | −0.00006333 | 1.30 × 10⁻⁶ | 9.99 |

第 351–400 步的 Cᴅ 峰峰值为 5.58 × 10⁻¹¹。远场净质量流量为 −3.67 × 10⁻¹⁰ kg/s。两种迭代长度用于检查数值稳定性，飞翼只测试了一个网格密度。

另一轮仅给定几何、来流和目标 y⁺=1，模型选择 SA、翼面目标尺寸 2.25 mm、最小尺寸 0.225 mm、25 层棱柱、首层全厚 0.01293 mm。已独立检查配置回执。该轮按指令只写入设置。采用这套首层厚度时的实际 y⁺ 待求解验证。

## 独立螺旋桨台架

选用西门子教程 *Moving Reference Frames: Marine Propeller in Open Water* 的 Potsdam Propeller Test Case (PPTC) 外形。空气台架用于测试从几何到求解的流程。水中台架另行匹配实验来流与介质，以无量纲载荷作对照。[SVA 试验几何与数据](https://www.sva-potsdam.de/en/potsdam-propeller-test-case-pptc/)

旋转域、静止域分别从 STEP 导入，保留叶片及叶尖、轮毂、接口、入口、出口和轴壁。转静交界两面成对耦合；两区共用连续体；Lab 旋转轴为 +X、轴心为原点、转速 900 rpm。空气测试设置 SST、入口轴向速度 −12 m/s、出口表压 0 Pa。在叶片、叶尖和轮毂上积分压力与剪切，T 沿 +X，Q 绕 +X。

一次完整的六轮空白工程测试得到 403,922 个单元并求解 100 步。独立进程读回旋转区 265,211 个单元、静止区 138,711 个单元，接口面积匹配为 100.000% / 99.997%。第 100 步的有符号轴向力为 −2.4881 N、轴向力矩为 +0.12973 N·m，进出口质量流量相对不平衡约 0.0104%。该空气台架的 J=3.2，使用指定的无棱柱粗网格，载荷只作流程读回。

另一套 327,582 单元的网格在相同转速下得到约 91.59% / 91.21% 的界面匹配率。定版插件求解后记录每对内部界面的两侧匹配率，任何一侧低于 99% 时在聊天中提示检查未耦合面。这里的 99% 用于提示，实际通量及载荷还需核查。

403,922 单元的空气算例从第 100 步续至第 400 步后，独立读回 T = −2.4082 N、Q = +0.12428 N·m、进出口流量相对不平衡 0.00467%。末 50 步 T 和 Q 的峰峰值分别为 0.00980 N 与 0.000566 N·m。空气载荷的精度尚无同工况实验对照。

定版安装包的六轮完整螺旋桨对话用时 422 秒，其中 48 次 Flash 请求合计 77.8 秒。服务端记录输入 898,960 tokens，其中 518,144 命中缓存，输出 6,513 tokens；耗时包含本机共享 CPU 上的划网格、求解和保存。单独的飞翼续算与残差核对用了 2 次模型请求。

## 水中螺旋桨与实验对照

在教程副本中保留原有 2,492,695 单元、四个流体区域、上下游延长段、转静界面和物理设置。清除原流场，核对迭代数由 2500 归零。使用 Flash 冷启动求解 400 步，再用交付 NBM 续算 5 步。分别重开两份保存文件读数。直径 0.25 m、转速 15 s⁻¹、水密度 998.67 kg/m³、进速系数 J=0.60。[SVA 敞水实验报告，第 4–5 页、工况和测量表](https://www.sva-potsdam.de/wp-content/uploads/2016/03/smp11_case21_eval_OWT.pdf)

| 系数 | 冷启动第 400 步 | 最终包第 405 步 | SVA 实验 | 与实验的差别 |
|---|---:|---:|---:|---|
| Kₜ | 0.6287985 | 0.6288032 | 0.6288 | 按实验表的四位小数相同 |
| 10 Kq | 1.4262349 | 1.4262517 | 1.3964 | +2.14% |

405 步时推力 551.924 N、轴力矩 31.2969 N·m。进出口质量流量相对不平衡 0.000225%，叶片壁面平均 y⁺ 为 65.42。教程载荷监视器每 500 步采样，这里比较的是保存流场上直接计算的报告值。对照覆盖该桨的一个敞水工况；整机与桨相互干扰、瞬态滑移网格和网格收敛性均待独立验证。

## 异常识别

- 对一份粗多面体网格，有限体积旋转域的轴向端点超出 CAD 约 6.14 mm。插件给出不一致位置并阻止求解。
- 一份早期粗水桨算例完成了 200 步，但连续性残差达到 5.3 × 10⁶。再次要求运行 5 步，插件保存第 205 步、标记残差异常并把任务记为未完成。相同诊断在正常飞翼从 400 续至 405 步时通过。
- 用户要求先划网格、暂不求解时，检查实际体网格。残差诊断用于识别非有限值或多方程显著持续增长；运行满指定步数只确认求解器执行。

## Regression coverage

The automated suites checked 28 controller behaviours, 55 receipt/intent/diagnostic cases, 15 aerodynamic report scenarios and 12 local security checks. These are local regression tests in addition to the licensed STAR and live Flash runs. Accuracy checks require matching geometry, operating conditions and reference quantities. [NASA CFD verification assessment](https://www.grc.nasa.gov/www/wind/valid/tutorial/verassess.html)
