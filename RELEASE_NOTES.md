# GoStar 0.6.14

- Mesh receipts expose the saved maximum skew angle, threshold counts and first-layer coverage in chat, including meshes that pass on the first attempt.
- A completed mesh operation is reused when the same turn requests it again with unchanged settings. A new turn can explicitly regenerate the mesh.
- When a measured hotspot refinement fails, GoStar can remove that control and try a curvature and surface-growth adjustment. Each candidate is compared with the original mesh, with the result recorded in the task receipt.

[LA-8 全机验证](docs/VALIDATION_0614.md)

# GoStar 0.6.13

- Mesh repair feeds measured skewness, cell counts and wall coverage back to the selected model. The chat summary shows the same before-and-after values.

# GoStar 0.6.12

- Generated volume meshes now report high-skew cell counts, Lab coordinates, and prism membership. Existing meshes expose the same diagnostic and an improvement action.
- For a localized cluster on a uniquely sized wall, GoStar can trial a surface refinement at the measured location. If a compact patch loses first-layer coverage, a second local control is tried before acceptance. The comparison includes face validity, cell quality, positive volume and wall coverage.
- The built-in CFD guide also works when the optional local tutorial directory is absent.

[半机翼网格实测记录](docs/VALIDATION_0612.md)

# GoStar 0.6.11

- Mesh edits follow through to generation of the affected volume mesh. A settings-only request defers generation.
- An explicit steady-flow run without a step count uses a single 100-step trial. Requests for status read the current progress and failure reason.
- External-flow setup reads the half-model cut plane and applies the requested incidence before meshing.

[对话执行与实测记录](docs/VALIDATION_0611.md)

# GoStar 0.6.10

- New polyhedral external meshes use native surface and core quality controls. Existing operations expose each setting separately. GoStar reads back actual first-layer coverage and locates faces with nonpositive height in Lab coordinates.
- Surface wrapping accepts an explicit zero gap-closure size. When area changes substantially, the plugin measures axis-aligned end openings. An authorized planar cap creates a separate part and the next wrap reports areas against both the original STL and the capped input.
- The illustrated test guide includes seven cases, quantitative before/after comparisons and four installed-panel regressions using DeepSeek Flash.

[中文图文手册](docs/PLUGIN_TEST_GUIDE.zh-CN.md)

# GoStar 0.6.9

- Export surface pressure, pressure coefficient and wall y⁺ at finite-volume boundary face centres, including Lab coordinates. Each CSV has a verified face count, field ranges and a path relative to the selected SIM.
- Read signed report values and both interface area-match percentages after a requested solver run. The chat includes the actual iteration range, values and units.
- Create a native geometry scene for CAD and STL, resolve geometry part selections to their STAR display surfaces, and confirm the selection after writing. Scalar, mesh and vector scenes remain available.
- Apply an explicitly supplied first-layer thickness when meshing an external body. A requested CSV with unavailable field values returns an explanation and leaves the output directory free of partial results.
- Give the selected model the verified Lab velocity, selected wall controls and prism settings after an external-domain operation. A later clarification can be checked against those saved settings within the same turn.
- The Chinese test guide includes the DeepSeek prompts and results for seven cases and two missing-field checks. Its lookup table maps 16 GoStar operations to the chat turns that exercised them and the values checked in STAR.

[插件使用与实测手册](docs/PLUGIN_TEST_GUIDE.zh-CN.md)

# GoStar 0.6.8

- Bind an installed Java method to a live SIM receiver. For creation, the selected model can provide the desired concrete type and name. GoStar searches the installed type graph for an owning manager, prepares the exact factory call and returns the new child for further edits.
- Validate property changes using a before value, explicit units for dimensional quantities, and a fresh native read after writing. Task-local binding receipts carry the target and arguments through preview and execution.
- Rotate linked rotor assemblies around individual hubs or a shared Lab axis, including blade transforms, rotating cylinders, MRF axes and shaft moments. Remeshing reports the wall counts and both sides of every rotor interface.

# GoStar 0.6.7

- Ask about a capability, supply a missing value in a later turn and continue working on the same SIM. A clarification can also follow a native preflight rejection.
- Translate a complete rotor layout or a selected group in one operation. Each blade, cylinder, rotating frame and associated shaft moment origin follows its own displacement. Clearance checks use the final positions of moving and stationary cylinders.
- The saved receipt identifies the moved regions, displacement and geometry update. Existing volume meshes are marked for regeneration.

对话支持先询问可行性、再补充参数并执行。多桨平移以整组最终坐标校验，支持连续修改及精确选取部分旋转域。[对话实测](docs/VALIDATION_067.md)

# GoStar 0.6.6

- Close one free edge loop on an explicitly specified Lab plane and retain the original faceted part.
- Create an independent STAR Surface Wrapper for each STL assembly. Run its surface remesher immediately or resume a configured pair later.
- Return measured facet count, triangle shape, area and topology to the selected model. Report substantial area changes in chat.

新增 STL 半模平面封口、独立包面和纯表面重划，支持分步执行及质量读回。[实测结果](docs/VALIDATION_066.md)

# GoStar 0.6.5

- Create independent blade placements and cylindrical fluid parts from measured propeller solids. STL import accepts an explicit length unit and merges coincident vertices.
- Move a selected rotor assembly by Lab displacement or absolute hub position. Co-located shaft moments follow the rotor. A repeated absolute target leaves the geometry at the requested coordinate.
- Remesh connected rotor and stationary fluid volumes. Each receipt records cells, blade-wall faces, coupled interface faces and remaining parent faces. The panel names interfaces with uncovered faces, even when the two coupled face counts match.

新增多桨建域、联动移位与整组重划。对话可指定绝对轴心或相对位移，逐区核对网格和接口。

[Native validation](docs/VALIDATION_065.md)

# GoStar 0.6.4

- Added a compact CFD skill to the installed module. The selected model receives guidance for full wings, half models and steady rotating machinery.
- Added independent fluid regions from multiple STEP inputs, continuum assignment, internal fluid interfaces and signed-rpm rotating reference frames.
- Boundary actions accept the STAR class names returned by the live catalog and list each supported boundary type in the action's own help.
- Fixed full-wing far-field sizing and preflight feedback when the model selects a CAD body instead of its associated part.
- Show actual iterations, residuals and under-matched internal interfaces in the solve receipt. Detect sustained residual blow-up and preserve the saved result for diagnosis.
- Interpret an absolute iteration target using the current STAR iteration. A verified bounded run and residual readback finish directly in chat.

中文：新增整翼和螺旋桨的内置技能、多区域耦合与稳态旋转参考系，修正全模远场尺寸、连续导入和重复求解问题。

[Native Flash tests](docs/VALIDATION_064.md)

# GoStar 0.6.3

- Remove unused automatically generated boundaries after external-flow setup and repair.
- Add `cleanup_empty_boundaries` for existing simulations, without remeshing or solving.
- Remove zero-face boundary entries from static display selections during explicit cleanup; retain the display and all other selected objects.
- Retain boundaries with actual mesh faces, report references, interfaces or dynamic queries; report the reason for each retained item.
- Verify surviving boundary assignments, mesh counts and iteration counts after cleanup.

中文：修复外流场创建和重建后遗留空边界的问题；新增已有 SIM 的空边界清理操作，保留有效边界和计算设置。

[Test results](docs/VALIDATION_063.md)

# GoStar 0.6.2

- Load executable help only from the configured library directory.
- Use a private temporary directory for each plugin process.
- Bound incoming SSE lines before allocation.
- Redact credentials from errors, answers and fragmented streaming text.
- Simplify the English and Chinese README.

中文：修复帮助脚本来源、临时目录、流式响应长度和密钥回显四处问题；精简中英文 README。

[Security review](docs/SECURITY_REVIEW_062.md) · [Test results](docs/VALIDATION_062.md)

# GoStar 0.6.1

- Renamed the plugin, Tools menu entry, window, chat identity and transcript export to **GoStar**. Kept internal module/settings IDs for upgrade compatibility.
- Added complete native creation/update actions for force, moment, force coefficient and moment coefficient reports, including wall selections, directions, references, origin, representation, optional monitors and plots.
- Supports report setup before volume meshing through STAR's native latest-mesh proxy. Rejects missing references, duplicate names and overlapping boundary/surface selections before writes.
- Chat summaries list the settings actually changed. Raw diagnostics stay in task reports; report configuration is never presented as a new CFD result.
- Added a small public distribution and bilingual documentation. Optional help uses the local STAR installation; no commercial help corpus, credentials or user simulations are shipped.

中文：本版统一更名为 GoStar；补齐气动力/力矩及系数报告的一次完整配置与读回；可同时建立监视器和历史图；修正未划网格时的报告表示绑定，拒绝缺失参考量或重复积分选面。对话简要列出实际修改，完整诊断放在详情；安装包不含用户仿真、密钥或商业帮助副本。实测范围见 `docs/VALIDATION_061.md`。
