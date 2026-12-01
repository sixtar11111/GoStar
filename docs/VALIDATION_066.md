# GoStar 0.6.6 · STL surface preparation

GoStar adds three actions for faceted geometry in STAR-CCM+ 2406.0001 on Linux.

| Action | Input | Result |
|---|---|---|
| `cap_stl_symmetry_loop` | One faceted part, Lab axis, plane coordinate and tolerance in metres | A separate single-surface part with the single open contour on that plane triangulated. Multiple loops, intersecting contours and geometries crossing the plane are rejected. |
| `create_surface_wrapper` | One part, operation name, target and minimum sizes in metres, execution choice | An independent exterior part and, by default, a surface-only remesher. Set `remesh=false` for wrapping alone. A size-based gap closure is enabled only when specified. |
| `execute_surface_wrapper` | An existing exterior wrapper | Executes pending stages and measures their surfaces. The unique downstream surface remesher is selected automatically. A specific operation can be identified with `finish_id`. |

## Installed-panel test

A clean STAR profile loaded the release NBM and an empty SIM. The selected DeepSeek Flash model processed six Chinese instructions in one conversation. The first four turns imported the original Cessna airframe and nose propeller and prepared each separately. The last two imported a half-box reference and capped its four free edges on Lab Y = 0. Independent reopening confirmed the reference source had 10 triangles and remained open. Its capped copy had 12 triangles, closed and manifold.

| Public test part | Target / minimum | Gap closure | Imported faces | Wrapped faces | Remeshed faces | Faces with q < 0.2, initial → final |
|---|---|---|---:|---:|---:|---:|
| Cessna exterior panels | 40 / 12 mm | 18 mm | 11,295 | 248,058 | 278,096 | 23.196% → 0.00935% |
| Cessna nose propeller and spinner | 8 / 2 mm | Off | 646 | 40,926 | 42,736 | 10.526% → 0% |

The shape measure is q = 4√3 A / Σ(edge length²). Both wrapped parts were closed and manifold. The remeshed airframe grew from 68.96 to 108.97 m². STAR identified inflated baffles on the open panel geometry. The nose assembly grew from 0.685 to 0.889 m². Chat flags absolute area changes greater than 10% for geometric review. These open rendering assets exercise the workflow and require engineering geometry review for aerodynamic use. The run stopped at the surface stage with zero regions and zero solver iterations.

The independent check matched the surface description to its owning remesher before exporting the final triangles. The automated regression also exercised setup-only requests, rejected inverted sizes, rejected an unrelated finishing operation, and resumed the saved configuration. The unchanged-source check and all six panel turns passed.

Public geometry came from the [FlightGear Cessna 172P source model](https://github.com/c172p-team/c172p/blob/10a26158b6456244d84cbac27e6882bdc807f98c/Models/c172-common.ac).
