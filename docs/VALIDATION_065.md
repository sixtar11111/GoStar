# GoStar 0.6.5 · Propeller positioning and meshing

## How the tests were run

STAR-CCM+ 2406.0001 (19.04.009-R8) on Linux. A four-propeller assembly was exercised through the installed panel using the selected DeepSeek Flash model. The panel received three Chinese instructions in one conversation: translate one assembly by 40 mm, place a different shaft at absolute Lab coordinates, and regenerate the mesh for all five regions. The two public models below exercised the same packaged native actions from empty simulations. Each saved mesh was reopened in a separate STAR process.

## What was measured

| Geometry | Rotor regions | Stationary regions | Coupled faces per side | Unpaired parent faces |
|---|---:|---:|---|---:|
| Four-propeller assembly, direct panel output | 4 | 1 | 41,636, 41,664, 41,990 and 42,626 | 1 |
| Four-propeller assembly after local interface refinement | 4 | 1 | 41,593, 41,657, 41,990 and 61,464 | 0 |
| OpenVSP twin propeller | 2 | 1 | 11,232 and 11,441 | 0 |
| FlightGear Cessna 172P | 1 | 1 | 5,061 | 0 |

The fourth interface of the direct four-rotor output retained one uncovered face on the rotor side. Its measured area was 6.4975 × 10⁻⁶ m², against 21.5666 m² of coupled rotor-side area. A separate serial re-intersection reproduced the residual face. On a separate copy, changing the two target surface sizes for that interface from 50 mm to 37.5 mm with the minimum size held at 5 mm produced 3,375,050 cells. Independent reopening gave zero uncovered faces across all four pairs. The panel names each affected interface and reports the remaining count on each side. The delivery build repeats the four-rotor, position-and-restore chat test. Compared with the complete three-turn mesh run, the only changed module entries are the result formatter and its embedded CFD guide; the operation implementations are byte-identical.

The four-propeller test measured changes to the actual saved blade surfaces, shaft origins, cylinder end points and rotor-specific moment-report origins. Independent surface exports also covered the two untouched rotors and the airframe. The checks preserve the initial solver iteration counter. This release validates positioning, mesh regeneration and coupling. Aerodynamic load prediction requires a flow solution.

## Public geometries

- **OpenVSP.** The wing, pod and paired three-blade propellers come from the project's unsteady propeller example. We read the exported geometry as metres for this fixture. After shifting one shaft by (−0.05, 0, +0.04) m, the saved mesh contains 97,578 cells. An earlier mesh left two uncovered faces on each side of one interface. Applying matched surface sizes to the two sides removed them. An undersized rotor enclosure and a proposed overlap of the two parallel cylinders were rejected during setup. [Upstream example](https://github.com/OpenVSP/OpenVSP/blob/ca4958f2cf98d5e787a2a3fa37efb497e4903902/examples/scripts/VSPAERO_UnsteadyProp.vspscript)
- **Cessna 172P.** The source is a FlightGear visual model. The fixture uses closed exterior surfaces reconstructed from the fuselage, appendages and propeller, including the spinner. The source shaft was moved forward for cowl clearance during setup. The subsequent test moved the assembly another 0.08 m along negative X. The saved mesh contains 184,982 cells, including 23,661 in the rotating region. [Upstream aircraft geometry](https://github.com/c172p-team/c172p/blob/10a26158b6456244d84cbac27e6882bdc807f98c/Models/c172-common.ac)

## Using the actions on another assembly

Supply the rotor identity, shaft axis, coordinate frame, length units and either the requested displacement or the final shaft coordinate. For a new rotor, also identify the blade's source shaft point, cylinder radius and axial limits. The placement action resolves the attached geometry and reference frame in the current simulation. The remesh action updates all connected volume-mesh inputs, then reports per-region cells, blade-wall faces, coupled face counts on each side of every interface and the remaining uncovered faces. Fixed bodies with different names and asymmetric shaft positions are covered by the test fixtures.

## Repeating the native position test

The source distribution includes `tests/RotorMove065Native.java`. Set `GOSTAR_TEST_MODULE` to the absolute path of the built or installed `local-starccm-assistant.jar` and `GOSTAR_TEST_ROTOR` to a rotating region in the test SIM. Run the macro on a copy of the SIM. It moves the assembly 1 mm along Lab X, repeats the resulting absolute target, restores the original shaft position and checks the other shafts throughout. It writes a `PASS RotorMove065Native` line on success and leaves the saved SIM untouched. This test passed on both the public single- and twin-rotor simulations.
