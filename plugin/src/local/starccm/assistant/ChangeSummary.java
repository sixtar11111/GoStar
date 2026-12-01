package local.starccm.assistant;
import java.util.*;
/** Human-readable receipts are derived from verified writes, never from the model's completion claim. */
final class ChangeSummary {
 static String unplannedCause(List<Map<String,Object>> inspections,int journalSize,List<String> remaining,int iteration){
  for(int i=inspections.size()-1;i>=0;i--){
   var row=inspections.get(i);
   if(!"preflight_rejection".equals(row.get("scope")))continue;
   // A later write can resolve the rejected step. Older reports did not store journal_size.
   if(!(row.get("journal_size") instanceof Number n?n.intValue()==journalSize:journalSize==0))break;
   var reason=java.util.regex.Pattern.compile("(?m)^reason=(.+)$").matcher(String.valueOf(row.get("result")));
   if(!reason.find())continue;
   String raw=reason.group(1).strip();
   if(raw.startsWith("run_solver缺少")||raw.startsWith("steps必须")||raw.contains("求解步数与当前请求不符")){
    String why=raw.startsWith("steps必须")?"迭代步数须为 1 到 100000 的整数":raw.contains("缺少或误填")?"方案未提供有效的整数步数":"方案的步数未通过本次请求的校验";
    return "本轮未完成。求解预检未通过，"+why+"。当前迭代 "+iteration+" 步。";
   }
   String known=CodexAssistant.failureReason(raw);
   if(known!=null)return known;
   return "本轮未完成。执行前的参数校验未通过。"+shortNativeCause(raw);
  }
  if(!remaining.isEmpty())return "本轮未完成。"+shortNativeCause(remaining.get(0).replaceFirst("^配置检查[：:]",""));
  return "本轮未完成。规划结束时仍没有可执行的下一步。";
 }
 private static String shortNativeCause(String raw){
  String text=raw.split("(?i)[\\[\\]{}\\x60]|；(?:例如|实际|操作 ID)|,\\s*(?:actual|requested)=",2)[0].strip();
  if(text.isEmpty()||text.matches("(?s).*(?:\\b[a-zA-Z]+_[a-zA-Z_]+\\b|\\b(?:id=|type=|expected_state)|\\b[A-Za-z]+\\([^)]*\\)).*"))
   return "所选操作的目标或参数未满足执行条件。";
  return CodexAssistant.diagnosticSentence(text);
 }
 static String render(List<Map<String,Object>> journal,String note,String outcome){
  List<Map<String,Object>> saved=new ArrayList<>();for(Map<String,Object> r:journal)if("saved".equals(r.get("status")))saved.add(r);
  StringBuilder out=new StringBuilder(saved.isEmpty()?"failed".equals(outcome)?"本轮操作未完成，未新增已保存修改。":"本轮没有新增已保存修改。":"已保存 "+saved.size()+" 项修改"+("completed".equals(outcome)?"，处理完成。":"，任务尚未全部完成。"));
  List<Map<String,Object>> exports=journal.stream().filter(r->"exported".equals(r.get("status"))).toList();
  if(saved.isEmpty() && exports.isEmpty() && note!=null){
   for(String line:note.split("\\R"))if(line.startsWith("停止原因：未读到可采样的解场")||line.startsWith("停止原因：当前网格上的场数据含缺失值"))
    return line.substring("停止原因：".length());
  }
  if (!exports.isEmpty() && saved.isEmpty()) out.setLength(0);
  int i=0;for(Map<String,Object> row:saved)out.append('\n').append(++i).append(". ").append(item(row));
  for (var export:exports) { if (!out.isEmpty()) out.append('\n'); out.append(item(export)); }
  LinkedHashSet<String> notices=new LinkedHashSet<>();for(Map<String,Object> row:saved){Map<?,?> actual=map(row.get("actual"));for(Map<?,?> receipt:List.of(actual,map(actual.get("recommended_defaults"))))if(receipt.get("notices") instanceof List)for(Object n:(List<?>)receipt.get("notices"))notices.add(String.valueOf(n));}for(String n:notices)out.append("\n注意：").append(n);
  String issue=CodexAssistant.failureReason(note);
  boolean alarmReported=note!=null&&note.startsWith("已保存实际求解结果。残差")&&saved.stream().anyMatch(row->Boolean.TRUE.equals(map(map(row.get("actual")).get("numerical_diagnostics")).get("requires_review")));
  if(issue==null&&!alarmReported&&(!"completed".equals(outcome)||(saved.isEmpty()&&exports.isEmpty()))){
   issue=CodexAssistant.userFacingMessage(note==null?"":note.replace("本任务未执行任何写入。\n",""));
   String stopped=issue.lines().filter(line->line.startsWith("停止原因：")).findFirst().orElse("");
   if(!stopped.isBlank())issue=stopped.substring("停止原因：".length()).strip();
   else issue=issue.trim();
   if(issue.length()>400)issue=issue.substring(0,400)+"…（剩余说明见详情）";
  }
  if(issue!=null&&!issue.isBlank()) {
   String stage=failedStage(journal);
   if(!stage.isEmpty())out.append("\n停止位置：").append(stage).append("。");
   out.append("\n").append(issue);
   if(journal.stream().anyMatch(row->"requires_restore".equals(row.get("status"))))out.append(" 当前内存可能含有部分修改，请核对后再保存。");
  }
  if(saved.stream().anyMatch(row->Set.of("configure_prism_layers","configure_surface_prisms","limit_prisms_to_surfaces").contains(String.valueOf(row.get("kind")))))out.append("\n棱柱参数已设置；实际 y⁺ 需求解后验证。");
  if(saved.stream().anyMatch(row->Set.of("prepare_external_aero","repair_external_aero","execute_mesh").contains(String.valueOf(row.get("kind"))))
    &&journal.stream().noneMatch(row->"run_solver".equals(row.get("kind"))) && !"failed".equals(outcome))
   out.append("\n本轮未启动流动求解。");
  return out.toString();
 }
 private static String failedStage(List<Map<String,Object>> journal){
  for(int i=journal.size()-1;i>=0;i--){
   var row=journal.get(i);
   if(!Set.of("requires_restore","failed","attempted","rolled_back").contains(String.valueOf(row.get("status"))))continue;
   String stage=String.valueOf(map(row.get("actual")).get("stage"));
   String label=switch(stage){case "domain"->"建立外域";case "cad_boolean"->"流体域布尔运算";case "classify_faces"->"边界面识别";case "region_recreation","regions_boundaries"->"区域和边界设置";case "physics_profile"->"物理模型设置";case "flow_conditions"->"来流工况设置";case "mesh_controls"->"网格参数设置";case "execute_mesh"->"体网格生成";default->"";};
   if(!label.isEmpty())return label;
   return switch(String.valueOf(row.get("kind"))){case "execute_mesh"->"体网格生成";case "run_solver"->"流动求解";case "prepare_external_aero","repair_external_aero"->"外流场设置";case "configure_flow_conditions"->"来流条件设置";default->String.valueOf(row.getOrDefault("target_name",""));};
  }
  return "";
 }
 static String name(Map<String,Object> row){return String.valueOf(row.getOrDefault("target_name","当前仿真"));}
 static Map<?,?> map(Object o){return o instanceof Map?(Map<?,?>)o:Map.of();}
 static Object value(Map<?,?> m,String key,Object fallback){return m.containsKey(key)?m.get(key):fallback;}
 static String item(Map<String,Object> r){
  String kind=String.valueOf(r.get("kind")),target=name(r);Map<?,?> a=map(r.get("recommended")),actual=map(r.get("actual"));String n=String.valueOf(value(a,"name",target));
  switch(kind){
  case SurfaceFieldExport.ACTION:{
   Map<String,String> labels=Map.of("Pressure","静压","PressureCoefficient","压力系数","AbsolutePressure","绝对压力","WallYplus","壁面 y⁺");
   String fields=String.join("、",list(actual.get("fields")).stream().map(x->labels.getOrDefault(String.valueOf(x),String.valueOf(x))).toList());
   return "已导出“"+actual.get("boundary")+"”的"+fields+"，共 "+actual.get("rows")+" 个面中心，Lab 坐标。\n文件（相对于 SIM 所在目录） "+actual.get("relative_path");
  }
  case "create_aerodynamic_report":case "configure_aerodynamic_report":return aerodynamicSummary(a,actual);
  case "invoke_api":if(actual.get("created") instanceof Map<?,?> created)return "已创建“"+created.get("name")+"”（"+String.valueOf(created.get("class")).replaceFirst("^.*[.$]","")+"），已读回并保存"+(Boolean.FALSE.equals(actual.get("enabled"))?"为停用":"")+"。";return "“"+String.valueOf(value(actual,"target_name",target))+"”的"+apiProperty(String.valueOf(value(actual,"property","扩展属性")))+"："+fmt(actual.get("before"))+" → "+fmt(actual.get("actual"))+(String.valueOf(value(actual,"unit","")).isBlank()?"":" "+actual.get("unit"))+"（已读回并保存）。";
  case "configure_coefficient_report":case "configure_plane_section":case "create_monitor_plot":case "configure_scalar_display":return commonSummary(r,a,actual);
  case "create_parts_from_cad":return "从3D-CAD创建关联CAD部件，已验证实体来源；创建/跳过详情见报告，源CAD保留。";
  case "configure_physics_profile":case "configure_external_physics":return "完整物理模型链已配置并读回："+(String.valueOf(actual.get("profile")).contains("sst")?"稳态可压缩理想气体、耦合流/能量、RANS-SST":"稳态可压缩理想气体、耦合流/能量、RANS-SA")+"，壁面处理“"+human(String.valueOf(actual.get("wall_treatment")))+"”；新增："+(actual.get("enabled_models_added") instanceof List?String.join("、",((List<?>)actual.get("enabled_models_added")).stream().map(x->human(String.valueOf(x))).toList()):"详见报告")+"。";
  case "configure_flow_conditions":return flowSummary(actual)+"。";
  case "prepare_external_aero":case "repair_external_aero":return externalAeroSummary(a,actual);
  case "create_block":return "创建外域“"+n+"”：角点 "+fmt(a.get("min_m"))+" → "+fmt(a.get("max_m"))+" m。";
  case "improve_mesh_quality":return "网格“"+target+"”"+meshNotice(actual)+"。";
  case "update_block":return "外域“"+target+"”尺寸：角点 "+fmt(a.get("min_m"))+" → "+fmt(a.get("max_m"))+" m。";
  case "import_cad_model":return "导入 3D-CAD 模型“"+n+"”，读回 "+list(actual.get("body_ids")).size()+" 个几何体。";
  case "repair_cad_model":return "已修复工作 CAD 模型，读回 "+list(actual.get("body_ids")).size()+" 个几何体；特征和几何测量见详情。";
  case "import_cad":return actual.containsKey("length_unit")?"已导入 STL，长度单位 "+actual.get("length_unit")+"，已合并重合顶点。":"已导入 CAD，文件路径见详情。";
  case "create_subtract":return "创建减运算“"+n+"”，输入："+selections(r)+"；"+booleanMode(actual)+"。";
  case "execute_boolean":return "更新减运算“"+target+"”的流体域输出。";
  case "create_regions":return "创建区域，输入："+selections(r)+"。";
  case "create_volume_mesh":return "创建网格操作“"+n+"”："+("trimmed".equals(a.get("mesh_type"))?"切割体":"多面体")+"，基准尺寸 "+fmt(a.get("base_size_m"))+" m，棱柱层"+(Boolean.TRUE.equals(a.get("prism"))?"启用":"关闭")+"。"+(actual.containsKey("recommended_defaults")?" 已按参考长度 "+fmt(a.get("reference_length_m"))+" m 补充远场目标 "+fmt(((Number)a.get("reference_length_m")).doubleValue())+" m、全局最小 "+fmt(((Number)a.get("reference_length_m")).doubleValue()/1000)+" m、最大体尺寸 "+fmt(2*((Number)a.get("reference_length_m")).doubleValue())+" m、表面增长1.15、曲率30点"+("polyhedral".equals(a.get("mesh_type"))?"、体增长1.10":"")+"。":"");
  case "execute_mesh":{
   Object cells=value(actual,"cell_count",map(actual.get("quality_snapshot")).get("cell_count"));
   return "重新生成网格“"+target+"”"+(cells instanceof Number count?"，"+count.longValue()+" 个单元":"")+meshNotice(actual)+"。";
  }
  case "run_solver":{
   String result="求解“"+target+"”：迭代 "+fmt(actual.get("iteration_before"))+" → "+fmt(actual.get("iteration_after"))+"，"+(Boolean.TRUE.equals(actual.get("default_trial"))?"默认试算 ":"请求 ")+fmt(a.get("steps"))+" 步。";
   if(actual.get("iteration_before") instanceof Number start && actual.get("iteration_after") instanceof Number end && a.get("steps") instanceof Number budget && end.longValue()-start.longValue()<budget.longValue())
    result+=" 提前停止，实际完成 "+(end.longValue()-start.longValue())+" 步。";
   Map<?,?> diagnostics=map(actual.get("numerical_diagnostics"));
   if(Boolean.TRUE.equals(diagnostics.get("requires_review"))){
    boolean nonfinite=!list(diagnostics.get("nonfinite")).isEmpty();
    List<?> eq=list(diagnostics.get(nonfinite?"nonfinite":"sustained_growth"));
    String equation=eq.isEmpty()?"":String.join("、",eq.stream().limit(2).map(String::valueOf).toList())+(eq.size()>2?"等":"");
    return result+" "+equation+"残差"+(nonfinite?"出现非有限值":"持续增长")+"，本次载荷暂不可用。";
   }
   List<String> loads=new ArrayList<>();
   for(var entry:list(actual.get("report_values"))){
    Map<?,?> row=map(entry);
    loads.add(row.get("name")+" = "+(row.get("value") instanceof Number v?String.format(Locale.ROOT,"%.7g %s",v.doubleValue(),value(row,"unit","")).trim():"未取得有限值"));
   }
   if(!loads.isEmpty())result+=" 末步报告："+String.join("，",loads)+"。";
   List<String> matches=new ArrayList<>();
   for(var entry:list(map(actual.get("numerical_diagnostics")).get("internal_interfaces"))){
    var link=map(entry);
    if(link.get("side0_percent") instanceof Number left && link.get("side1_percent") instanceof Number right)
     matches.add(String.format(Locale.ROOT,"%s %.4f%% / %.4f%%",link.get("name"),left.doubleValue(),right.doubleValue()));
   }
   if(!matches.isEmpty())result+=" 界面两侧面积匹配率："+String.join("，",matches)+"。";
   Map<?,?> readings=map(map(actual.get("numerical_diagnostics")).get("residuals"));
   List<String> values=new ArrayList<>();
   for(var reading:readings.entrySet())if(map(reading.getValue()).get("last") instanceof Number last)
    values.add(reading.getKey()+" "+String.format(Locale.ROOT,"%.3g",last.doubleValue()));
   if(!values.isEmpty())result+=" 末步残差："+String.join("，",values)+"。";
   return result;
  }
  case "delete_object":return "删除“"+String.valueOf(value(actual,"deleted_name",target))+"”。";
  case "rename_object":return "重命名：“"+target+"” → “"+n+"”。";
  case "split_surfaces":return "拆分“"+target+"”的指定表面，角度 "+fmt(a.get("angle_deg"))+"°，当前共 "+size(actual.get("surface_ids"))+" 个表面。";
  case "set_prism_mesher":return "网格“"+target+"”的棱柱层网格器："+on(a.get("enabled"))+"。";
  case "configure_mesh_defaults":return "网格“"+target+"”默认配置："+meshDefaults(a)+"。";
  case "configure_boolean":return "减运算“"+target+"”："+(Boolean.TRUE.equals(a.get("cad_boolean"))?"CAD布尔，弦差 "+fmt(a.get("chord_tolerance_m"))+" m、表面公差 "+fmt(a.get("surface_tolerance_m"))+" m、角度 "+fmt(a.get("angle_deg"))+"°":"离散布尔")+"；输出需更新并重新核对引用。";
  case "configure_prism_layers":return "网格“"+target+"”棱柱层："+prism(a)+"。";
  case "configure_surface_prisms":return "局部控制“"+target+"”棱柱层："+("custom".equals(a.get("mode"))?prism(a):"disable".equals(a.get("mode"))?"禁用":"继承默认设置")+"。";
  case "limit_prisms_to_surfaces":return "棱柱作用范围：仅 "+selections(r)+" 加层，其余当前输入面禁用。";
  case "create_mesh_control":return "创建"+("surface".equals(a.get("control_type"))?"表面":"volume".equals(a.get("control_type"))?"体":"部件")+"控制“"+n+"”，选择："+selections(r)
    +(actual.containsKey("target_m")?"，目标尺寸 "+fmt(actual.get("target_m"))+" m":"")+(actual.containsKey("min_m")?"，最小尺寸 "+fmt(actual.get("min_m"))+" m":"")+"。";
  case "configure_surface_size":{
   var sizes=new ArrayList<String>();if(actual.containsKey("target_m"))sizes.add("目标尺寸 "+fmt(actual.get("target_m"))+" m");
   if(actual.containsKey("min_m"))sizes.add("最小尺寸 "+fmt(actual.get("min_m"))+" m");
   return "表面控制“"+target+"”："+String.join("，",sizes)+"。";
  }
  case "configure_volume_size":return "体控制“"+target+"”：单元尺寸 "+fmt(a.get("size_m"))+" m。";
  case "set_control_enabled":return "局部控制“"+target+"”："+on(a.get("enabled"))+"。";
  case "set_object_selection":case "set_part_selection":return "“"+target+"”的作用对象改为："+selections(r)+"。";
  case "create_flow_interface":return "创建流体内部界面 "+actual.get("name")+"，两侧 "+actual.get("boundaries");
  case PlanarStlCap.ACTION:return "在 "+actual.get("axis")+"="+actual.get("plane_m")+" m 的单一切口上封闭 "+actual.get("boundary_edges")+" 条自由边，新增 "+actual.get("cap_triangles")+" 个三角面，投影面积 "+shortNum(((Number)actual.get("projected_cap_area_m2")).doubleValue())+" m²；输出 "+actual.get("output_name")+"。";
  case SurfaceWrapping.ACTION: case SurfaceWrapping.RUN:{
   String detail="“"+target+"”的独立外表面“"+actual.get("output_name")+"”"+(actual.containsKey("target_m")?"，目标 / 最小尺寸 "+fmt(actual.get("target_m"))+" / "+fmt(actual.get("min_m"))+" m":"");
   if(!Boolean.TRUE.equals(actual.get("surface_executed")))return "已配置"+detail+"；等待执行。";
   Map<?,?> input=map(actual.get("input_surface")),wrapped=map(actual.get("wrapped_surface"));
   boolean finished=actual.get("remeshed_surface") instanceof Map;
   Map<?,?> last=finished?map(actual.get("remeshed_surface")):wrapped;
   return "已生成"+detail+"。原始 "+input.get("triangles")+" 面，闭合包面 "+wrapped.get("triangles")+" 面"
      +(finished?"，表面重划 "+last.get("triangles")+" 面":"")+"。低形状质量三角形（q<0.2）从 "+shortNum(((Number)input.get("below_q_0_2_percent")).doubleValue())+"% 变为 "+shortNum(((Number)last.get("below_q_0_2_percent")).doubleValue())+"%。表面积 "+shortNum(((Number)input.get("area_m2")).doubleValue())+" → "+shortNum(((Number)last.get("area_m2")).doubleValue())+" m²。"+(actual.containsKey("original_area_m2")?"相对封口前原件的面积变化 "+shortNum(((Number)actual.get("area_change_from_original_percent")).doubleValue())+"%。":"")+(actual.get("geometry_review") instanceof String warning?warning:"");
  }
  case RotorFluidPart.ACTION:return "已建立"+target+"的独立桨叶平移、旋转圆柱和流体部件。轴心 "+actual.get("origin_m")+" m，圆柱半径 "+actual.get("radius_m")+" m。";
  case RotorRotation.ACTION:return "已将 "+String.join("、",map(actual.get("shaft_axes_after")).keySet().stream().map(String::valueOf).toList())+" 绕"+("each_hub".equals(actual.get("pivot"))?"各自轴心":"指定公共轴点")+"沿 Lab "+actual.get("axis_lab")+" 旋转 "+actual.get("angle_deg")+"°，已更新桨叶、旋转圆柱、轴系及关联轴力矩。";
  case RotorAssembly.GROUP:return "已联动平移 "+actual.get("rotor_count")+" 组桨叶、旋转圆柱及参考系，Lab 位移 "+actual.get("delta_m")+" m。目标："+String.join("、",map(actual.get("origins_after_m")).keySet().stream().map(String::valueOf).toList())+"。几何已更新，体网格待重划。";
  case RotorAssembly.MOVE:return "移动"+target+"，Lab 位移 "+position(actual.get("delta_m"))+" m，轴心 "+position(map(actual.get("before")).get("origin_m"))+" → "+position(map(actual.get("after")).get("origin_m"))+" m。桨叶、圆柱两端和参考系已读回，随动桨矩报告 "+map(actual.get("after")).get("shaft_moments")+"。";
  case RotorAssembly.MESH:return "完成体网格，各区域单元数 "+actual.get("region_cells")+"，桨壁面数 "+actual.get("rotor_wall_faces")+"，接口耦合面 "+actual.get("interface_faces")+"。"+rotorInterfaceNotice(actual.get("uncoupled_parent_faces"));
  case RotatingRegion.ACTION:return "旋转参考系 "+actual.get("name")+"，"+shortNum(((Number)actual.get("rpm")).doubleValue())+" rpm，轴 "+actual.get("axis")+"，轴心(m) "+actual.get("origin_m");
  case "cleanup_empty_boundaries":return cleanupSummary(actual);
  case "create_boundary":return (Boolean.TRUE.equals(actual.get("reused_existing"))?"复用现有空边界“":"创建边界“")+n+"”："+type(a.get("boundary_type"))+"，表面："+selections(r)+(Boolean.TRUE.equals(actual.get("reused_existing"))?"；已有边界参数保留。":"。");
  case "set_boundary_type":return "边界“"+target+"”改为"+type(a.get("boundary_type"))+"。";
  case "create_physics_continuum":return "创建物理连续体“"+n+"”"+(a.containsKey("profile")?"，物理档 "+a.get("profile"):"")+(a.containsKey("region_ids")?"，已绑定 "+list(actual.get("bound_region_ids")).size()+" 个区域":"")+"。";
  case "create_report":return "创建报告“"+n+"”（"+human(String.valueOf(a.get("report_type")))+"）。";
  case "create_report_monitor":return "为“"+target+"”创建监视器“"+n+"”。";
  case "set_report_field":Map<?,?> refs=map(r.get("reference_names"));return "报告“"+target+"”：场函数改为“"+value(refs,"field_id","已记录场函数")+"”"+(refs.containsKey("representation_id")?"，表示改为“"+refs.get("representation_id")+"”":"")+"。";
  case "create_field_function":return "创建"+("VECTOR".equals(a.get("field_type"))?"矢量":"标量")+"场函数“"+n+"”，定义和量纲已读回。";
  case "create_global_parameter":return "创建"+("vector".equals(a.get("parameter_type"))?"矢量":"标量")+"参数“"+n+"”，数值/表达式和量纲已读回。";
  case "create_plane_section":return "创建截面“"+n+"”：原点 "+fmt(a.get("origin_m"))+" m，法向 "+fmt(a.get("normal"))+"。";
  case "create_scene":return "创建“"+n+"”"+switch(String.valueOf(a.get("scene_type"))){case "geometry"->"几何";case "mesh"->"网格";case "scalar"->"标量";case "vector"->"矢量";default->"";}+"场景。";
  case "create_sum_report":return "创建求和报告“"+n+"”，引用报告："+selections(r)+"。";
  case "field":return path(String.valueOf(r.get("parameter")))+"：已更新表达式，定义见详情。";
  default:
   return path(String.valueOf(r.get("parameter")))+"："+choice(r,r.get("before"))+" → "+choice(r,r.get("actual"))+(String.valueOf(r.getOrDefault("unit","")).isBlank()?"":" "+r.get("unit"))+"。";
  }
 }
 static String cleanupSummary(Map<?,?> actual){
  List<String> names=new ArrayList<>();for(Object raw:list(actual.get("removed")))names.add(String.valueOf(map(raw).get("name")));
  Set<String> displays=new LinkedHashSet<>();for(Object raw:list(actual.get("reference_updates")))displays.add(String.valueOf(map(raw).get("displayer_name")));
  int kept=size(actual.get("kept_empty"));return "清理空边界 "+names.size()+" 个"+(names.isEmpty()?"":"："+String.join("、",names))+"。"+(kept>0?"保留 "+kept+" 个仍有网格面、引用或受管理的空条目，原因见详情。":"")+(displays.isEmpty()?"":"同步清理显示器 "+String.join("、",displays)+" 中对这些空边界的选择，其他选面保留。")+"有效边界、体网格及迭代数保持。";
 }
 static String aerodynamicSummary(Map<?,?> requested,Map<?,?> receipt){
  Map<?,?> actual=map(receipt.get("report"));if(actual.isEmpty())actual=map(receipt.get("actual"));
  boolean create="create_aerodynamic_report".equals(requested.get("type"));List<String> items=new ArrayList<>();
  String kind=String.valueOf(value(actual,"report_kind",requested.get("report_kind")));
  String label=Map.of("force","力","moment","力矩","force_coefficient","力系数","moment_coefficient","力矩系数").getOrDefault(kind,"气动力");
  for(String[] f:new String[][]{{"direction","方向",""},{"origin_m","原点"," m"},{"reference_density_kg_m3","参考密度"," kg/m³"},{"reference_velocity_m_s","参考速度"," m/s"},{"reference_area_m2","参考面积"," m²"},{"reference_length_m","参考长度"," m"},{"reference_pressure_pa","参考压力"," Pa"}})
   if(requested.containsKey(f[0]))items.add(f[1]+"="+brief(actual.get(f[0]))+f[2]);
  if(requested.containsKey("selection_ids"))items.add("选面="+String.join("、",list(actual.get("selection_names")).stream().map(String::valueOf).toList()));
  if(create||requested.containsKey("coordinate_system_id"))items.add("坐标系="+value(actual,"coordinate_system","已读回"));
  if(create||requested.containsKey("representation_id"))items.add("表示="+value(actual,"representation","已读回"));
  if(create||requested.containsKey("force_component"))items.add("积分分量="+Map.of("PRESSURE","压力","SHEAR","剪切","PRESSURE_AND_SHEAR","压力+剪切").getOrDefault(String.valueOf(actual.get("force_component")),"已读回"));
  if(create||requested.containsKey("use_idealization"))items.add("理想化映射="+on(actual.get("use_idealization")));
  if(receipt.containsKey("monitor"))items.add("监视器="+map(receipt.get("monitor")).get("name"));
  if(receipt.containsKey("plot"))items.add("绘图="+map(receipt.get("plot")).get("name"));
  return (create?"创建":"修改")+label+"报告“"+value(actual,"name",requested.get("name"))+"”："+String.join("；",items)+"（已读回并保存；未计算新的气动力数值）。";
 }
 static String apiProperty(String property){return Map.ofEntries(Map.entry("Value","数值"),Map.entry("SIValue","SI数值"),Map.entry("SIVector","SI向量"),Map.entry("Definition","表达式"),Map.entry("Selected","选项"),Map.entry("MaximumNumberSteps","最大步数"),Map.entry("DisplayMeshBoolean","网格线显示")).getOrDefault(property,property.replaceAll("([a-z])([A-Z])","$1 $2"));}
 static String commonSummary(Map<String,Object> row,Map<?,?> requested,Map<?,?> receipt){
  Map<?,?> actual=map(receipt.get("actual"));List<String> items=new ArrayList<>();
  String[][] fields={{"reference_density_kg_m3","参考密度"," kg/m³"},{"reference_velocity_m_s","参考速度"," m/s"},{"reference_area_m2","参考面积"," m²"},{"reference_length_m","参考长度"," m"},{"direction","方向","（单位向量）"},{"origin_m","原点"," m"},{"normal","法向","（单位向量）"},{"range_si","色标范围","（SI）"}};
  for(String[] f:fields)if(requested.containsKey(f[0]))items.add(f[1]+"="+fmt(value(actual,f[0],requested.get(f[0])))+f[2]);
  Map<?,?> refs=map(row.get("reference_names"));for(String[] f:new String[][]{{"coordinate_system_id","坐标系"},{"field_id","场函数"},{"representation_id","表示"}})if(requested.containsKey(f[0]))items.add(f[1]+"="+value(refs,f[0],"已指定并读回"));
  if(requested.containsKey("selection_ids"))items.add("作用对象="+selections(row));
  if(requested.containsKey("monitor_ids"))items.add("监视器="+selections(row));
  if(requested.containsKey("automatic_range"))items.add("自动色标="+on(requested.get("automatic_range")));
  if(requested.containsKey("show_mesh"))items.add("网格线="+on(requested.get("show_mesh")));
  String target=String.valueOf(value(requested,"name",name(row)));
  return "“"+target+"”："+String.join("；",items)+"（已读回并保存）。";
 }
 /** Compress the known recipe, not the journal. Independent/unknown writes stay individually visible. */
 static String externalAeroSummary(Map<?,?> action,Map<?,?> receipt){
  List<String> lines=new ArrayList<>();
  lines.add(externalExecution(receipt));
  var boundary=step(receipt,"geometry_boundaries");var physics=step(receipt,"physics_profile");
  List<String> geometry=new ArrayList<>();
  if(receipt.containsKey("domain_mode"))geometry.add("half".equals(receipt.get("domain_mode"))?"半模外域":"全模外域");
  var bounds=map(receipt.get("domain_bounds_m"));
  if(bounds.get("min_m") instanceof List && bounds.get("max_m") instanceof List)geometry.add("外域角点 "+brief(bounds.get("min_m"))+" → "+brief(bounds.get("max_m"))+" m");
  if(action.containsKey("symmetry_axis")&&action.containsKey("symmetry_plane_m"))geometry.add("对称面 "+action.get("symmetry_axis")+"="+brief(action.get("symmetry_plane_m"))+" m");
  if(!step(receipt,"cad_boolean_settings").isEmpty())geometry.add("已更新流体域");
  for(var b:boundary.entrySet())geometry.add(type(b.getKey())+" "+size(map(b.getValue()).get("surfaces"))+" 面");
  if(!geometry.isEmpty())lines.add(String.join("，",geometry)+"。");
  List<String> flow=new ArrayList<>();
  if(!physics.isEmpty())flow.add(String.valueOf(physics.get("profile")).contains("sst")?"稳态 SST":"稳态 SA");
  var si=map(step(receipt,"flow_conditions").get("requested_SI"));
  add(flow,"Mach ",si,"mach","");add(flow,"速度 ",si,"velocity_m_s"," m/s");
  if(receipt.get("angle_of_attack_deg") instanceof Number incidence){
   String axis=String.valueOf(value(receipt,"positive_incidence_axis","")).toUpperCase(Locale.ROOT);
   flow.add("迎角 "+brief(incidence)+"°"+(axis.isBlank()?"":"（正向偏向 Lab "+axis+"）"));
  }
  add(flow,"静温 ",si,"static_temperature_K"," K");add(flow,"静压 ",si,"absolute_static_pressure_Pa"," Pa");
  if(!flow.isEmpty())lines.add(String.join("，",flow)+"。");
  List<String> mesh=new ArrayList<>();int cleaned=0;
  for(Object raw:list(receipt.get("changes"))){
   String c=String.valueOf(raw);
   if(c.startsWith("网格Base=")){
    String[] chunks=c.split("；");mesh.add(briefNumbers(chunks[0]).replace("网格Base=","基准尺寸 "));
    for(String ch:chunks)if(ch.contains("翼面目标="))mesh.add(briefNumbers(ch).replace("仅翼面目标=","翼面目标 ").replace("、最小=","、最小 ").replace("。",""));
   }else if(c.startsWith("清理空边界"))cleaned++;
   else if(!(c.startsWith("原生网格质量控制")||c.startsWith("仅真实机翼面添加棱柱")||c.startsWith("边界“")||c.startsWith("CAD布尔及")||c.startsWith("外域角点")||c.startsWith("区域已绑定连续体")||c.startsWith("来流/材料/")||c.startsWith("已在全部几何")))lines.add(CodexAssistant.userFacingMessage(c));
  }
  var prisms=map(receipt.get("prism_settings"));
  if(prisms.get("layers") instanceof Number layer)mesh.add(layer.intValue()+" 层棱柱"+(prisms.get("first_layer_m") instanceof Number height?"，首层设置 "+brief(1000*height.doubleValue())+" mm":""));
  if(!map(receipt.get("mesh_quality_controls")).isEmpty())mesh.add("已配置网格质量优化");
  if(cleaned>0)mesh.add("清理 "+cleaned+" 个空边界");
  if(!mesh.isEmpty())lines.add(String.join("，",mesh)+"。");
  return String.join("\n",lines);
 }
 static List<?> list(Object value){return value instanceof List?(List<?>)value:List.of();}
 static Map<?,?> step(Map<?,?> receipt,String name){for(Object raw:list(receipt.get("steps"))){Map<?,?> s=map(raw);if(name.equals(s.get("step")))return map(s.get("actual"));}return Map.of();}
 static void add(List<String> fields,String label,Map<?,?> values,String key,String unit){if(values.containsKey(key))fields.add(label+brief(values.get(key))+unit);}
 static String brief(Object value){
  if(value instanceof Number){double d=((Number)value).doubleValue();return Double.isFinite(d)?java.math.BigDecimal.valueOf(d).round(new java.math.MathContext(6)).stripTrailingZeros().toPlainString():"无有效读数";}
  if(value instanceof List)return "("+String.join(", ",((List<?>)value).stream().map(ChangeSummary::brief).toList())+")";
  return fmt(value);
 }
 static String briefNumbers(String text){
  java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}_.])[-+]?(?:\\d+\\.\\d+|\\d+[eE][-+]?\\d+)(?:[eE][-+]?\\d+)?(?![A-Za-z\\d_])").matcher(text);StringBuffer out=new StringBuffer();
  while(m.find()){String number=m.group();try{number=brief(Double.valueOf(number));}catch(NumberFormatException ignored){}m.appendReplacement(out,java.util.regex.Matcher.quoteReplacement(number));}m.appendTail(out);return out.toString();
 }
 static String externalExecution(Map<?,?> receipt){
  if(!Boolean.TRUE.equals(receipt.get("meshing_executed")))return Boolean.FALSE.equals(receipt.get("meshing_executed"))?"外流场已配置，本步骤未划网格。":"外流场已配置，未取得体网格执行回执。";
  Map<?,?> q=map(receipt.get("quality_snapshot"));
  String cells=q.get("cell_count") instanceof Number count?"，"+count.longValue()+" 个体单元":"";
  return "外流场已配置并划网格"+cells+meshNotice(receipt)+"。";
 }
 static String flowSummary(Map<?,?> receipt){
  Map<?,?> si=map(receipt.get("requested_SI")),actual=map(receipt.get("actual")),initial=map(actual.get("initial"));List<String> fields=new ArrayList<>();
  add(fields,"Mach ",si,"mach","");add(fields,"初始速度 ",si,"velocity_m_s"," m/s");add(fields,"静温 ",si,"static_temperature_K"," K");add(fields,"绝对静压 ",si,"absolute_static_pressure_Pa"," Pa");
  add(fields,"参考压力 ",actual,"reference_pressure_Pa"," Pa");add(fields,"表压 ",receipt,"gauge_pressure_Pa"," Pa");
  add(fields,"湍黏比 ",initial,"turbulent_viscosity_ratio","");add(fields,"湍流强度 ",initial,"turbulence_intensity","");
  return "已设置初始条件和开放边界："+String.join("，",fields);
 }
 static String nativeFlowDetails(Map<?,?> receipt){if(receipt.get("steps") instanceof List)for(Object raw:(List<?>)receipt.get("steps")){Map<?,?> step=map(raw);if("flow_conditions".equals(step.get("step")))return "\n    "+flowSummary(map(step.get("actual")));}return "";}
 static String selections(Map<String,Object> row){Object v=row.get("selection_names");return v instanceof List&&!((List<?>)v).isEmpty()?String.join("、",((List<?>)v).stream().map(String::valueOf).toList()):"已记录的选择对象（见详情）";}
 static int size(Object o){return o instanceof Collection?((Collection<?>)o).size():0;}
 static String booleanMode(Map<?,?> receipt){Map<?,?> actual=map(receipt.get("actual"));if(!actual.containsKey("cad_boolean"))actual=receipt;if(!Boolean.TRUE.equals(actual.get("cad_boolean")))return "采用离散布尔，共面接触质量须核验";Map<?,?> t=map(actual.get("cad_tessellation"));return "CAD布尔，弦差 "+fmt(t.get("chord_tolerance_m"))+" m、表面公差 "+fmt(t.get("surface_tolerance_m"))+" m、离散角度 "+fmt(t.get("curve_angle_deg"))+"°";}
 static String prismSummary(Map<?,?> quality) {
  long faces=0, positive=0;
  for(Object raw:list(quality.get("wall_prism_height_ranges"))){
   Map<?,?> counts=map(map(raw).get("first_prism_coverage"));
   if(counts.get("wall_faces") instanceof Number n && counts.get("positive_faces") instanceof Number p){
    faces+=n.longValue();positive+=p.longValue();
   }
  }
  return faces==0?"":"；首层高度为正的壁面中心 "+positive+" / "+faces;
 }
 static String degrees(Object value){return value instanceof Number n?String.format(Locale.ROOT,"%.2f",n.doubleValue()):fmt(value);}
 static String coverageComparison(Map<?,?> before,Map<?,?> after){
  if(!before.containsKey("positive_first_layer_faces")||!after.containsKey("positive_first_layer_faces"))return "";
  return "；壁面正首层覆盖 "+before.get("positive_first_layer_faces")+"/"+before.get("wall_faces")+" → "+after.get("positive_first_layer_faces")+"/"+after.get("wall_faces");
 }
 static String meshNotice(Map<?,?> receipt){
  var q=map(receipt.get("quality_snapshot"));
  if(q.isEmpty())return "；没有可用的网格质量读数";
  var facts=new LinkedHashSet<String>();
  var repair=map(q.get("quality_improvement"));
  if(!"accepted".equals(repair.get("status"))){
   var values=MeshTrialQuality.values(q);
   String max=values.containsKey("max_skew_deg")?degrees(values.get("max_skew_deg"))+"°":"未能读回";
   String counts=MeshTrialQuality.count(q,"at_least_90")>=0 && MeshTrialQuality.count(q,"at_least_120")>=0
       ?"；≥90° / ≥120° 单元 "+values.get("at_least_90")+" / "+values.get("at_least_120"):"";
   facts.add("当前最大偏斜角 "+max+counts+prismSummary(q));
  }
  if(repair.get("attempts") instanceof List<?> attempts && attempts.size()>1){
   var first=map(attempts.get(0));var metrics=map(first.get("quality"));
   if("rejected".equals(first.get("status")) && metrics.containsKey("max_skew_deg"))
    facts.add("首次试改最大角 "+degrees(metrics.get("max_skew_deg"))+"°，"+first.get("reason"));
  }
  if(!repair.isEmpty()){
   var before=map(repair.get("before"));var after=map(repair.get("candidate"));
   switch(String.valueOf(repair.get("status"))){
    case "accepted" -> facts.add("已采用"+repair.get("strategy")+"，最大偏斜角 "+degrees(before.get("max_skew_deg"))+"° → "+degrees(after.get("max_skew_deg"))+"°，≥90° 单元 "+before.get("at_least_90")+" → "+after.get("at_least_90")+"，≥120° 单元 "+before.get("at_least_120")+" → "+after.get("at_least_120")+coverageComparison(before,after));
    case "restored_settings" -> facts.add(repair.get("reason")+"，已按原参数重划并复核"+(repair.containsKey("alternative_file")?"；候选 SIM 路径见本轮回执":""));
    default -> facts.add("保留当前网格："+repair.get("reason"));
   }
  }
  var locations=repair.isEmpty()?map(q.get("skew_cells")):map(repair.get("locations_before"));
  Map<?,?> worst=Map.of();double peak=-1;
  for(Object item:list(locations.get("regions"))){
   var region=map(item);
   if(region.get("max_deg") instanceof Number n && n.doubleValue()>peak){worst=region;peak=n.doubleValue();}
  }
  if(!worst.isEmpty())facts.add((repair.isEmpty()?"最差单元":"原网格最差单元")+"位于 "+worst.get("region")+"，Lab "+position(worst.get("worst_lab_m"))+" m");
  for(String kind:List.of("mesh_geometry_issues","warnings","read_errors")){
   for(Object raw:list(q.get(kind))){
    String original=String.valueOf(raw);
    String message=original.split("（经验筛查线|；不能用于正常流动求解|；本次测量仅描述|；没有用零值代替|，位置见首层覆盖记录",2)[0]
        .replace("CellQuality","单元质量").replace("FaceValidity","面有效性").replace("VolumeChange","相邻单元体积比").replace("SkewnessAngle","偏斜角");
    message=CodexAssistant.userFacingMessage(briefNumbers(message)).replaceFirst("[。；]+$","");
    if(!message.isBlank())facts.add(message);
   }
  }
  if(!facts.isEmpty())return "；网格检查："+String.join("；",facts.stream().limit(4).toList())+(facts.size()>4?"；另有 "+(facts.size()-4)+" 项":"");
  return "inspected".equals(q.get("status"))?"":"；网格质量读回不完整";
 }
 static String position(Object value){
  if(!(value instanceof List<?> vector))return fmt(value);
  List<String> components=new ArrayList<>();
  for(Object component:vector){
   if(!(component instanceof Number n)||!Double.isFinite(n.doubleValue()))return fmt(value);
   components.add(java.math.BigDecimal.valueOf(n.doubleValue()).round(new java.math.MathContext(12)).stripTrailingZeros().toPlainString());
  }
  return "("+String.join(", ",components)+")";
 }
 static String rotorInterfaceNotice(Object raw){
  Map<?,?> faces=map(raw);
  if(faces.isEmpty())return "尚未取得未配对面数。";
  List<String> open=new ArrayList<>();
  for(var entry:faces.entrySet()){
   if(!(entry.getValue() instanceof List<?> pair)||pair.size()!=2||!(pair.get(0) instanceof Number a)||!(pair.get(1) instanceof Number b))return "接口计数不完整，详见任务报告。";
   if(a.longValue()>0||b.longValue()>0)open.add(entry.getKey()+" 两侧剩余 "+a.longValue()+" / "+b.longValue()+" 个面");
  }
  return open.isEmpty()?"所有已检查的转静接口均已完整配对。":"存在未配对面："+String.join("；",open)+"。请核对剩余面积和两侧表面网格。";
 }
 static String shortNum(double v){return String.format(Locale.ROOT,"%.6g",v);}
 static String meshDefaults(Map<?,?> a){Map<String,String> labels=Map.of("farfield_target_m","远场表面目标","global_min_m","全局最小表面","maximum_cell_m","最大体尺寸","surface_growth","表面增长率","volume_growth","体增长率","curvature_points","曲率每圆点数","min_face_quality","表面最小质量","fix_bad_cells","不良体单元修正","post_optimize","网格后优化","optimization_cycles","优化轮数");List<String> values=new ArrayList<>();if(a.containsKey("base_size_m"))values.add("基准尺寸 "+fmt(a.get("base_size_m"))+" m");for(String key:List.of("farfield_target_m","global_min_m","maximum_cell_m","surface_growth","volume_growth","curvature_points","min_face_quality","fix_bad_cells","post_optimize","optimization_cycles"))if(a.containsKey(key))values.add(labels.get(key)+" "+fmt(a.get(key))+(key.endsWith("_m")?" m":""));return String.join("、",values);}
 static String prism(Map<?,?> a){String result=fmt(a.get("layers"))+" 层，首层全厚 "+fmt(a.get("first_layer_m"))+" m，增长率 "+fmt(a.get("growth_ratio"));try{double n=((Number)a.get("layers")).doubleValue(),h=((Number)a.get("first_layer_m")).doubleValue(),r=((Number)a.get("growth_ratio")).doubleValue();double total=r==1?h*n:h*Math.expm1(n*Math.log(r))/(r-1),last=h*Math.pow(r,n-1);result+="，总厚 "+shortNum(total)+" m、末层厚 "+shortNum(last)+" m";}catch(Exception ignored){}return result;}
 static String type(Object v){return Map.of("wall","壁面","symmetry","对称面","velocity_inlet","速度入口","pressure_outlet","压力出口","freestream","自由流").getOrDefault(String.valueOf(v),"边界类型（见详情）");}
 static String on(Object v){return Boolean.TRUE.equals(v)?"启用":"关闭";}
 static String fmt(Object v){if(v==null)return "未记录";if(v instanceof Boolean)return on(v);if(v instanceof Number){double d=((Number)v).doubleValue();return Double.isFinite(d)?java.math.BigDecimal.valueOf(d).stripTrailingZeros().toPlainString():"无有效读数";}if(v instanceof List)return "("+String.join(", ",((List<?>)v).stream().map(ChangeSummary::fmt).toList())+")";return human(String.valueOf(v));}
 static String choice(Map<String,Object> row,Object v){Map<?,?> choices=map(row.get("choices"));return fmt(value(choices,String.valueOf(v),v));}
 static String path(String p){String[] parts=p.split(" / ");List<String> out=new ArrayList<>();for(String x:parts)if(!Set.of("Models","Default Controls","Physics Values","Physics Conditions","Constant","Value","Meshers").contains(x))out.add(human(x));return String.join(" › ",out);}
 static String human(String v){
  Map<String,String> words=Map.ofEntries(Map.entry("Reference Pressure","参考压力"),Map.entry("Reference Values","参考值"),Map.entry("Initial Conditions","初始值"),Map.entry("Velocity","速度"),Map.entry("Velocity Magnitude","速度大小"),Map.entry("Static Temperature","静温"),Map.entry("Pressure","表压"),Map.entry("Constant","常数"),Map.entry("Field Function","场函数"),Map.entry("Composite","分量组合"),Map.entry("Base Size","基准尺寸"),Map.entry("Target Surface Size","目标表面尺寸"),Map.entry("Minimum Surface Size","最小表面尺寸"),Map.entry("Flow Direction Specification","流向指定方式"),Map.entry("FlowDirectionOption.COMPONENTS","矢量分量"),Map.entry("FlowDirectionOption.BOUNDARY_NORMAL","边界法向"),Map.entry("FlowDirectionOption.ANGLES","角度"),Map.entry("InletVelocityOption.COMPONENTS","速度分量"),Map.entry("InletVelocityOption.MAGNITUDE_DIRECTION","速度大小与方向"));
  if(words.containsKey(v))return words.get(v);
  if(v.startsWith("star.")){String name=v.substring(v.lastIndexOf('.')+1);return Map.ofEntries(Map.entry("SteadyModel","稳态"),Map.entry("TurbulentModel","湍流"),Map.entry("SaTurbModel","SA湍流方程"),Map.entry("SpalartAllmarasTurbulence","Spalart–Allmaras模型"),Map.entry("SaLowYplusWallTreatment","SA低y⁺壁面处理"),Map.entry("SaAllYplusWallTreatment","SA全y⁺壁面处理"),Map.entry("KwAllYplusWallTreatment","SST全y⁺壁面处理"),Map.entry("SstKwTurbModel","SST湍流方程"),Map.entry("RansTurbulenceModel","RANS模型"),Map.entry("SingleComponentGasModel","单组分气体"),Map.entry("IdealGasModel","理想气体"),Map.entry("ThreeDimensionalModel","三维"),Map.entry("CoupledFlowModel","耦合流"),Map.entry("CoupledEnergyModel","耦合能量"),Map.entry("AreaAverageReport","面积平均"),Map.entry("ForceCoefficientReport","力系数"),Map.entry("PressureBoundary","压力出口"),Map.entry("InletBoundary","速度入口"),Map.entry("SymmetryBoundary","对称面"),Map.entry("WallBoundary","壁面")).getOrDefault(name,name.replaceAll("(Model|Report)$","").replaceAll("([a-z])([A-Z])","$1 $2"));}
  if(v.matches("[A-Za-z]+Option\\.[A-Z_]+"))return v.substring(v.indexOf('.')+1).toLowerCase(Locale.ROOT).replace('_',' ');
  return v;
 }
}
