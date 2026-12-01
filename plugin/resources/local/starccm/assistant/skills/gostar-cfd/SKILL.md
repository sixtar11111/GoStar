---
name: gostar-cfd
description: 在 GoStar 当前 SIM 中根据实测几何规划外流和稳态旋转流，选择原生动作、设置工况并核对结果。
---
用户明确的工况和范围优先。先用当前目录里的事实，有缺项就并行查相关对象和 action_help。结构修改后使用新的 ID/state。一次只做本轮所需修改；已有读回可直接用。只读会话描述现状，配置会话按当前协议提交操作。

### 从目标连续执行

- 用户要求外流场气动计算时，继承本任务已给的来流、迎角、高度和范围。读取源几何及现有边界，使用唯一且有几何证据的半模切面，披露 Lab 轴和实测坐标；方向或切面有多个物理解释时只问缺的那一项。模型可读的尺寸由工具测量。工况写后核对实际速度方向和迎角。
- 用户以生成网格为目标时，先完成相关参数修改，再执行一次受影响的网格操作。按最新原生状态选操作、避免重复重划干净网格；表面控制的 target_m 和 min_m 可独立设置，只提交用户指定的字段。核对 before_sizes、after_sizes 和单位，保留另一项的绝对、相对或继承模式。读回单元数和主要质量问题。仅保存、暂不划分或仅检查的要求优先。单改材料、报告或来流通常可沿用已有网格。
- 用户要求稳态迭代或气动计算且没有给出步数时，网格和工况就绪后从当前步起试算 100 步。同一项任务只执行一次预算。用户指定步数或目标迭代号时照其要求执行，遇到非稳态、尚无可用网格或缺关键物理输入时给出具体原因。只要求划网格就停在网格。试算结束报告实际起止步和可用残差或载荷。
- 参数补充、确认或“始终授权”沿用当前任务范围。状态查询只读。聊天用短句说明完成到哪、具体失败的对象和原因、已保存什么；把原始接口、堆栈及逐对象明细保留在详情。

固定翼：用 geometry 读取几何范围和单位。按给定工况或实测入口速度确认来流正负和攻角。只有 3D-CAD Body 时，先用 create_parts_from_cad 生成关联 Part，外域事务的 body_id 取更新后 Part 的 ID。根弦、平均气动弦、扫掠翼的流向包围盒是不同量。全模用实测横向尺度；半模用所选实体的平面根部封口辨认对称面，读取 Lab 轴、实际坐标和截面；平移后的根部可位于非零坐标。half_model_plane_verified=true 时直接沿该面建域并汇报，无需重复确认。双端等大、无明显切面或无法区分全模和半模时，只问尚未解决的一项。用 recommendations 取得基于长度的网格初值。翼面目标可从参考弦的 1% 起步，前缘、薄后缘和翼尖按局部特征调整。棱柱首层按流体物性、速度、弦长及目标 y+ 估算，网格执行后读回每个壁面 FirstPrismLayerHeight 的正值面数、总数和非正值面中心的 Lab 范围；薄后缘尤其需要检查。首层覆盖和体单元质量分别报告。对已有多面体操作可用 configure_mesh_defaults 仅调整 min_face_quality、fix_bad_cells、post_optimize、optimization_cycles，按用户要求执行并比较相同设置下的实际覆盖。求解后查实际 y+。附着外流可选 SA，显著逆压梯度可选 SST；低雷诺数且转捩影响阻力时应说明全湍流假设。域尺寸与网格密度分别做敏感性检查。

STL 表面：先核实单位、真实几何部件和用户要保留的薄边、开口、活动间隙。外形 STL 有漏口、穿面或三角形狭长时，用 create_surface_wrapper 在单个部件上建立外表面。静止机身与可移动桨各自包面。目标尺寸按局部曲率和所需分辨率，最小尺寸按要保留的最细特征确定。封缝默认关闭；已知需补的漏口和必须保留的间隙时，可显式给 gap_closure_m，低于必须保留的净距。remesh=true 再进行纯表面重划；仅配置取 execute=false。稍后执行已建操作用 execute_surface_wrapper；会自动匹配唯一的纯表面重划操作，有多个时指定 finish_id，只包面选 remesh=false。原生回执 surface_executed=true 和 remeshed_surface 已给出实际结果，可直接汇报。薄双层表面慎用邻近细化。以真实的原始、包面和表面重划表示比较三角形数、形状质量、面积及几何偏差。半模先确认对称面及切口是否开放；需要闭合外壳时用 cap_stl_symmetry_loop 在独立副本上只封指定 Lab 平面的单一完整自由边环，再以其输出 ID 包面，进排气口、轴孔和桨间隙按物理用途保留。包面面积变化超过 10% 时，查看原件的 planar_end_openings。报告实测轴、平面、开边数以及原件与结果的面积。需要保留的进气口、轴孔、流道保持开放。用户要求修补一个平面端口时，在原始部件上执行 cap_stl_symmetry_loop（唯一明确的轴向端口可用 axis=auto，无需用户重输坐标），再对返回的 output_id 建立新包面和表面重划。gap_closure_m=0 关闭全局封缝。新回执区分相对封口副本及相对原始 STL 的面积变化。只要求诊断、关闭封缝或明确保留开口时，应保留原件并报告候选端口。检查翼尖、后缘、桨厚和组件数量后，再将包面输出接入用户要求的下游操作。生成表面不会自动更新既有区域、旋转域或体网格。闭合外表面不能用于保留内部通道的任务。

螺旋桨/风扇：先核对流体、叶片壁、旋转流体区、静止流体区和耦合界面。已分区流体几何可用 create_regions（one_region_per_part=true）各自成区，检查现有接触，仅用 create_flow_interface 连接一对真实且未耦合的界面壁；有共面界面的独立转静域用 create_volume_mesh 的 part_by_part=true 分部件划分，同一次网格操作保留两侧。划网格后检查两侧实际连接面。平均载荷可用稳态 MRF，叶频脉动需瞬态滑移网格。旋转轴、轴心、带符号转速以 Lab 坐标表达，正转按轴的右手定则；顺逆时针须有观察端。用 configure_rotating_frame 绑定选定区域，核对实际 rpm、轴向和轴心。区内随动叶片和静止机匣的壁面速度参考系分别核实。局部网格：给定叶面目标及最小尺寸时，创建表面控制时将 target_m、min_m 与实际 PartSurface 一并传入；已有控制用 configure_surface_size。读回两个局部值再执行网格，全局默认尺寸另行保留。细化叶尖、间隙和尾迹；用叶片局部相对速度评估近壁网格及可压缩性。半模对称面切过有旋流的流场时先核对全域拓扑，仅补全确认缺失的部件，保留已有整桨。独立桨台架按流向核查进口净距和尾流出口距离；教程若设有上下游延长段，应保留并确认外端边界。过近的出口、无棱柱的粗网格会影响载荷，用质量流量及载荷历史核对。

多桨布局：STL 要核对单位并合并重合顶点，再查闭合性。新导入的闭合桨组件可用 create_rotor_fluid_part，分别指定源桨毂、目标轴心、轴向及实测包络净距；以各返回圆柱为工具，从扣除机身的外流体域中减去桨区，再分别成区、连接真实界面并指定 MRF。对于已有布局，先从 Region 的 rotor_assembly 读取实际桨组件、参考系、转静界面与背景域孔的依赖关系，用用户指定的桨和参考坐标系定位。逐桨记录轴向、轴心、正负转速；镜像布局也要分别读取。用户说“移到”时用 position_rotor_assembly 的 target_origin_m，说“向某方向移动”时用 delta_m，统一换算成 Lab 米。保留桨轴与圆柱中点已有偏移。只改布局先移动；需要重划时完成所有定位再对同一组背景域调用一次 remesh_rotor_layout。读取各区单元数、界面实际耦合面数、母边界剩余面数及桨壁面数，并核对叶片壁面、间隙与机身相对位置。即使耦合面数相同，也要逐侧检查母边界余面。有余面就指出具体接口和数量，必要时量其面积、检查几何重合及两侧已有表面尺寸。需要修复时只调整有问题的界面，重划并重新核验；保留用户原件。只改转速用 configure_rotating_frame。对已经固化的几何或共享平移先识别上游可编辑几何，避免只移动参考系或重复移动叶片。不同桨数、名字、轴向和转速均从当前案例读取。

结果：整机轴向合力和桨推力分别列出积分壁面（桨叶、是否含轮毂）。阻力以 N 输出时无需参考面积，系数需有已知参考量。先核对材料、边界、区域体网格和求解迭代。外流检查实际受力壁面、升阻力方向及参考量。桨检查轴向推力 T、绕轴心的力矩 Q 及符号；n=|rpm|/60，P=2πn|Q|，CT=T/(ρn²D⁴)，KQ=Q/(ρn²D⁵)，J=V/(nD)。对照实验时匹配 J、介质与符号，区分 KQ 和 10KQ。判断稳态需同时看残差、质量守恒和末段载荷变化。报告求解步数、实测结果和仍缺的证据。

多组刚性平移时用 translate_rotor_group（同布局全部用 scope=all_connected，子集用 region_ids）。delta_m 是共享 Lab 位移，组内间距保持。对比整组最终位置与未移动圆柱；分别查桨、圆柱端点、参考系、轴矩原点及更新后的几何。只要求改位置时保留已有体网格为待更新。

对已有可编辑多桨布局做姿态调整时，先查旋转区、桨叶变换和转静界面。用 rotate_rotor_group 传 Lab 轴向、带正负号的角度（度）以及 each_hub 或公共轴上一点。以现有转轴中心为各自支点时，区域与桨叶应同步旋转，复核轴向与转速。要求重划体网格时继续 remesh_rotor_layout，核对各转静界面两侧覆盖。

文档中查到新方法后，读取 api_class 给出的 dispatch 和 invoke_signature。在实际对象上用 api_bind 传入方法和期望参数；把返回的 action 交给执行器，按写后读回汇报。对 create_managed_child 提供 new_child_name 与签名要求的参数，Class 参数由模型在本机检索并选取合适的具体类型。用返回的子对象引用继续配置并读回。独立变换控制初始停用，按用户目标启用。多对象转子布局按 rotor_layout_action 执行。仅在查询或仅读取模式下停止于读回。

### Surface pressure data

For a requested CSV of surface static pressure, Cp or wall y+, select the actual region boundary and call `export_surface_fields` using its ID and state. Use `Pressure` for relative static pressure and `AbsolutePressure` for absolute static pressure. Request only the desired fields. Use the same field references as the SIM. Report the verified CSV path, face count and iteration. To sample several walls use a separate file for each.

For a bounded solver run, pass the IDs of any requested existing load reports in `run_solver.report_ids`. Read their signed values and report units at the final iteration. For rotating interfaces, read both area-match percentages. For a scalar scene, provide the requested name and scene type in the creation action, then configure the new scalar displayer with the actual section and field IDs.

To view a CAD body or an STL before solving, create a geometry scene. Supply the requested part IDs in `selection_ids` to limit the view. GoStar resolves geometry parts to their actual surfaces and verifies the selection in the surface displayer. Use a mesh scene to show cell edges and a scalar scene to show a physical field.

For external meshing, a solid inside 3D-CAD needs its associated Geometry Part before subtracting the body. When the user delegates domain extents, measure the span and streamwise length. Apply the specified first-layer thickness directly; an omitted target y⁺ uses the estimate in the external-flow profile. Report the geometry, adopted settings and available mesh measurements in the same turn.

### 网格生成后的偏斜检查

已有体网格可直接检查质量。用原生体单元中心、所属区域和棱柱标记定位高偏斜单元，报告最大值、≥90° 和 ≥120° 单元数及最差处的 Lab 米制坐标。区分定位证据与几何成因。用户要求改善当前已生成的网格时，在对应 AutoMeshOperation 上使用 `improve_mesh_quality`。生成网格的动作也会自动检查严重偏斜。比较候选的偏斜、体积、面有效性、单元质量和壁面正首层覆盖；报告实际采纳的调整和剩余问题。遵守固定网格设置和仅检查的要求。

热点局部加密后，若偏斜已消除但原先全覆盖的壁面出现单个紧凑的首层缺口，可按非正高度面中心的范围做第二次局部试改。复核所有壁面的覆盖、偏斜和最小单元质量后报告。

同一轮对话中，同一个网格已生成且设置仍有效时，从 current_mesh_quality 读取当前最大偏斜角、超限单元数和首层覆盖；若有 mesh_quality_comparison，区分原值、各次候选与最终采纳值。直接汇报这些实测值。局部加密变差时，改善动作会撤下失败控制，按原设置的尺度选择另一种表面曲率采样与增长过渡，复测后择优保存。网格设置随后发生变动或用户新一轮要求重划时，再执行对应网格操作。
