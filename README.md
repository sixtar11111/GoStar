# GoStar

Use chat inside STAR-CCM+ to edit the active SIM, generate a mesh, run the solver and export results. [Simplified Chinese](README.zh-CN.md) · [Illustrated guide (Chinese PDF)](docs/GoStar-0.6.15-User-Guide.zh-CN.pdf)

## How to use GoStar

The instructions below use English translations of the GoStar interface labels.

1. **Install the plugin.** Download and extract `GoStar-0.6.15.zip` from the repository’s `dist/` directory. In STAR-CCM+, open **Tools → Plugins → Downloaded → Add Plugins**, select `plugin/GoStar-0.6.15.nbm`, install it and restart STAR. The tested environment is Linux with STAR-CCM+ 2406.0001 (19.04.009-R8) and Java 21.
2. **Connect the simulation and model.** Open an existing SIM or create and save a new one. Open **Tools → GoStar** and check the target simulation at the top of the panel. Under **Settings → Model connection**, choose one of the two options below.
3. **Send a request.** Choose **Auto Execute** to apply changes, **Preview First** to review a proposed edit, or **Q&A Only** to ask about the current setup. Name the object, describe the task and specify the operating conditions. Press **Ctrl+Enter** to send.
4. **Read the results.** Chat shows the saved changes and measured values. Open **Task report** for individual operations, parameter values and output paths. For a file named `wing.sim`, the Markdown and JSON reports are saved alongside it in `wing.sim.ai-reports/`.

For example, open a SIM with an existing volume mesh and send this request in automatic mode:

> Locate cells with a skewness angle of 90° or more in the full-aircraft mesh. Try improving the mesh, compare the maximum angle, the number of cells at or above 90° and first-layer wall coverage, then save the better mesh. Skip the flow solve.

To search the installed STAR help, use Python 3.10 or later and select the extracted `runtime/` folder under **Simulation ⋯ → Library directory**.

### Configure the model connection

**Option 1 — Use your local Codex CLI**

1. Install Codex CLI on the computer running STAR, under the same user account. Run `codex login` in a terminal and complete sign-in.
2. In GoStar, open **Settings → Model connection** and select **Codex CLI**. GoStar uses the CLI login and default model. Leave the API key field empty.
3. If STAR cannot find Codex, enter the full path to the `codex` executable in **Model settings**. On Linux, run `command -v codex` to find it.

**Option 2 — Use a provider API key**

1. Under **Settings → Model connection**, select **DeepSeek**, **Kimi (China)**, **Kimi (International)** or **Custom compatible API**.
2. Open **Model settings** and check the **Chat Completions URL** and **model ID**. The DeepSeek preset uses `https://api.deepseek.com/chat/completions`. For a third-party platform, enter its compatible endpoint and a model ID enabled for your account.
3. Select **Import API Key…**, paste the key issued by that same platform and save it. The key stays in memory for the current assistant panel. Import it again after reopening the panel.

Close Settings and select **More ⋯ → Check connection**. Once the model responds successfully, send your first task.

### Stop, regenerate and resume a conversation

In **Q&A Only**, API replies appear as they arrive. Click **Cancel** to keep the text already received. **Regenerate** answers the last question again in Q&A mode. Reopen the same saved SIM at the same path to resume the conversation. GoStar stores messages locally in `~/.gostar/chat.sqlite`. When the estimated history exceeds 2,000 tokens, requests use a memo and the latest four messages.

In the STAR 2406 GUI test with `deepseek-v4.1-flash`, the reply grew from 19 to 37 to 58 characters before cancellation. After restarting STAR, the question, partial reply and cancellation marker reappeared. [Screenshot after reopening](docs/figures/chat-0615-reopened.png)

## Supported features

| Workflow | Operations |
|---|---|
| Geometry and fluid domains | Import CAD, inspect dimensions and symmetry planes, build external domains, subtract solids and create fluid regions. Cap planar STL openings and generate an exterior surface with Surface Wrapper. |
| Meshing and quality | Set surface sizes, local refinement and prism layers. Generate surface or volume meshes, locate high-skew cells in Lab coordinates and compare peak angles, threshold counts and first-layer coverage. If local sizing worsens quality, try adjusting curvature resolution and surface growth. |
| Physics and solver | Set flow and boundary conditions, select SA or SST k-ω turbulence and wall treatment, run or continue for a specified number of iterations, and read back iteration counts and loads. |
| Propellers and rotating regions | Set axes, hub positions, speeds and rotor–stator interfaces. Translate or rotate selected propellers with their rotating regions, then check blade-wall faces and interface coverage after remeshing. |
| Reports and postprocessing | Create force, moment and coefficient reports, edit reference quantities, and create monitors, history plots, sections and scenes. Export static pressure, Cp, y⁺ and Lab coordinates at wall-face centres to CSV. |
| Java API | Search the installed STAR Java API, select objects in the active SIM, call matching methods to create child objects or edit properties, and read back the resulting values. |

## Test cases

| Case | Operation and measured result |
|---|---|
| RAE2822 airfoil | Exported static pressure and Cp at 260 wall-face centres from the SA solution. Matching the samples to STAR reference data by coordinate gave a maximum absolute Cp difference of zero. Reopening the SIM confirmed the subsequent switch to SST k-ω with All y+ wall treatment. [Test record](docs/PLUGIN_TEST_GUIDE.zh-CN.md) |
| Full flying wing | Imported a STEP file into an empty SIM and configured an external domain at sea-level Mach 0.15. An 8 mm target wing surface size, a 1 mm minimum and eight prism layers produced 664,071 volume cells. [Test record](docs/PLUGIN_TEST_GUIDE.zh-CN.md) |
| Half-wing | Located high-skew cells at a trailing-edge kink, refined the affected surface and restored local first-layer coverage. Maximum skewness fell from 156.33° to 88.59°. The count at or above 90° fell from 19 to zero, and all 85,048 wall-face centres had positive first-layer height. [Mesh sections](docs/VALIDATION_0612.md) |
| LA-8 full aircraft | DeepSeek Flash called GoStar to improve the coarse mesh. Local sizing raised peak skewness from 91.99° to 105.75°. GoStar removed that control and tried 36 curvature points per circle with a surface growth rate of 1.20. The saved mesh reached 88.54°, with the count at or above 90° down from two to zero. [Both mesh trials](docs/VALIDATION_0614.md) |
| PPTC single propeller in air | Continued a 900 rpm run from iteration 100 to 105. The signed reports returned −2.489601 N thrust and +0.1292351 N·m torque. The blade static-pressure export contained 43,563 rows. [Test record](docs/PLUGIN_TEST_GUIDE.zh-CN.md) |
| Four-propeller fixed-wing aircraft | Changed the c1 rotating region to 1,650 rpm and read back 1,800 rpm on each of the other three rotors. Created a Lab +X force report integrating pressure and shear on the w1 blade wall. [Test record](docs/PLUGIN_TEST_GUIDE.zh-CN.md) |
| Cessna 172P nose propeller | Wrapped the STL and computed an axial force of −47.5815 N along Lab +X at 1,000 rpm in a 20 m/s axial inflow. |

### Case gallery

| LA-8 aircraft geometry | LA-8 surface mesh at the wing root |
|---|---|
| ![LA-8 aircraft geometry](docs/figures/la8-aircraft-shape.png) | ![LA-8 surface mesh at the wing root](docs/figures/la8-aircraft-mesh.png) |

**Cessna 172P nose propeller residual history — 1,000 rpm, 20 m/s axial inflow**

![Cessna 172P nose propeller residual history — 1,000 rpm, 20 m/s axial inflow](docs/figures/cessna-residual-history.png)
