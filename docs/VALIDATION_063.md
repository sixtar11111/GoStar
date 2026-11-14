# GoStar 0.6.3 · Boundary cleanup validation

**Result: PASS.** Linux, STAR-CCM+ 2406.0001 / 19.04.009-R8, Java 21.

| Check | Result |
| --- | --- |
| Native half-model create/repair and cleanup | 25 checks passed; 1,860-cell synthetic mesh; CFD iteration 0 |
| Native full-model create/repair and cleanup | 25 checks passed; 1,386-cell synthetic mesh; CFD iteration 0 |
| Existing CRM copy | Removed 6 zero-face boundaries and their selections from 5 static displayers; 3,704,224 cells and iteration 0 retained |
| Independent CRM reopen | Boundary deletion persisted; surviving boundary types and selections retained; saved SIM hash unchanged |
| Multi-turn API controller | 28 checks passed, local loopback |
| Human-readable change summaries | 32 checks passed |
| Aerodynamic-report controller | 15 checks passed, local loopback |
| Existing security regressions | 12 checks passed |

Native coverage includes automatic removal of setup-owned boundaries, repeated cleanup, zero-geometry boundaries that still have real mesh faces, referenced/protected/query-driven boundaries, static-display reference updates that preserve all other selected objects, explicit prohibition of cleanup, and unchanged mesh/iteration state. Report and dynamic-query references remain protected. Automatic external-flow setup never detaches user display references; the explicit cleanup action supports bounded static-display detachment.

The CRM source was read from a copied input. No user-case meshing or CFD was run. The synthetic fixtures each generated one small mesh to exercise real mesh-face guards.

**Tested NBM SHA-256:** `684fc38e9cb9b7e56bc1b9f3abb0f965726675b35842fbcd790640c5fdbaa596`.

**CRM input SHA-256:** `9ef544d99a83a071dcaafec683d8f40c60cfe593d9d98a10a7231246c40593e1`.

**Cleaned CRM SIM SHA-256:** `13f29932840f9883340e869c3dc3188af36ddf3251831d4caf95de7dd5c9b51b`.

## Reproduce

```bash
python3 plugin/build_plugin.py
python3 tests/run_boundary063_native.py /tmp/gostar-boundary-native
bash tests/run_controllers_061.sh /tmp/gostar-boundary-controllers
bash tests/run_security062.sh /tmp/gostar-boundary-security
python3 packaging/build_distributions.py
python3 -m unittest discover -s tests -p 'test_gostar_release.py'
```

To exercise an existing case copy as well, append `--case-copy /absolute/path/to/copy.sim` to the native runner. It writes a separate cleaned SIM and reopens that file independently. Native tests use an isolated profile; test fixture classes are added only to that profile and do not ship in the NBM.

中文：半模、全模原生测试共 50 项通过；CRM 副本删除 6 个空边界并清理相关静态显示引用，保留 3704224 个单元、原边界配置和 0 次迭代；独立重开通过。对话、汇报、安全回归全部通过。用户算例未重新划网格或求解。
