package local.starccm.assistant;

import java.io.IOException;
import java.util.*;
import star.base.neo.*;
import star.base.report.*;
import star.common.*;
import star.meshing.*;

/** Small version-tested operation registry; model output never selects Java methods. */
final class WorkflowOperations {
    private final Simulation sim;
    private final SimulationActions general;
    private final NativeApiBridge nativeApi;
    private final Map<String,ClientServerObject> targets=new LinkedHashMap<>();
    private final Map<String,String> snapshots=new LinkedHashMap<>();
    private volatile MeshOperation runningMesh;
    private final Set<String> savedMeshOwners=new LinkedHashSet<>();

    void resetMeshFollowUp(){savedMeshOwners.clear();}
    // Observe the exact STAR owner. Following input parts instead would also
    // pick up independent operations which happen to consume the same geometry.
    void trackMeshOwner(ClientServerObject target){
        String id=meshOwnerId(target);
        if(!id.isEmpty())savedMeshOwners.add(id);
    }
    static String meshOwnerId(ClientServerObject target){
        Set<String> visited=new HashSet<>();
        for(ClientServerObject node=target;node!=null && visited.add(node.getObjectKeyAsString());node=node.getParent()){
            if(node instanceof AutoMeshOperation op)return op.getObjectKeyAsString();
            if(node instanceof CustomMeshControl c && c.getAutoMeshBase() instanceof AutoMeshOperation op)return op.getObjectKeyAsString();
            if(node instanceof Simulation)break;
        }
        return "";
    }
    void trackSavedMeshAction(Map<?,?> action,Map<String,Object> actual,String goal){
        String type=String.valueOf(action.get("type"));
        if(Set.of("configure_mesh_defaults","set_prism_mesher","configure_prism_layers","configure_surface_size",
                "configure_volume_size","configure_surface_prisms","set_part_selection","set_object_selection",
                "set_control_enabled","create_mesh_control","limit_prisms_to_surfaces").contains(type))
            trackMeshOwner(targets.get(action.get("id")));
        if(type.equals("invoke_api") && actual.get("mesh_owner_id") instanceof String id)savedMeshOwners.add(id);
        if(meshRequested(goal)||EngineeringIntent.aeroCalculationRequested(goal)){
            if(ExternalAeroWorkflow.supports(type) && actual.get("mesh_id") instanceof String meshId)
                savedMeshOwners.add(meshId);
            if(type.equals("create_volume_mesh") && actual.get("created") instanceof Map<?,?> created &&
                created.get("id") instanceof String id)savedMeshOwners.add(id);
        }
    }
    List<Map<String,Object>> pendingMeshes(String goal){
        List<Map<String,Object>> pending=new ArrayList<>();
        if(EngineeringIntent.meshForbidden(goal)||savedMeshOwners.isEmpty()&&!meshRequested(goal))return pending;
        var manager=sim.has(MeshOperationManager.class);
        if(manager==null)return pending;
        var candidates=manager.getObjects().stream().filter(AutoMeshOperation.class::isInstance).toList();
        for(MeshOperation op:candidates)
            if(op.isDirty() && (savedMeshOwners.contains(op.getObjectKeyAsString()) || savedMeshOwners.isEmpty()&&candidates.size()==1)){
                String id=op.getObjectKeyAsString();
                pending.add(Map.of("id",id,"name",op.getPresentationName(),"expected_state",ConfigurationEngine.stateToken(general.describe(op))));
            }
        return pending;
    }
    Map<String,Object> pendingSolveAction(int steps) {
        String id=sim.getObjectKeyAsString(),state=general.expectedState(id);
        if(state==null)return Map.of();
        return Map.of("type","run_solver","id",id,"expected_state",state,"steps",steps,"reason","按本轮求解要求执行 "+steps+" 步并核对实际迭代数。");
    }
    private String currentGoal="";
    private volatile boolean stopRequested;
    WorkflowOperations(Simulation sim){this(sim, () -> message -> {});}
    WorkflowOperations(Simulation sim,java.util.function.Supplier<java.util.function.Consumer<String>> progress){this.sim=sim;this.general=new SimulationActions(sim);this.general.progress=progress;this.nativeApi=new NativeApiBridge(sim,general::rootObjects);}

    static boolean meshRequested(String goal) { return EngineeringIntent.meshDisposition(goal)>0; }
    void refresh() {
        targets.clear();snapshots.clear();general.refresh();
        MeshOperationManager manager=sim.has(MeshOperationManager.class);
        if(manager!=null)for(MeshOperation op:manager.getObjects()) {
            add(op,"mesh_operation");
            if(op instanceof AutoMeshOperation)for(CustomMeshControl control:((AutoMeshOperation)op).getCustomMeshControls().getObjects())add(control,"mesh_control");
        }
        for(Report report:sim.getReportManager().getObjects())add(report,"report");
    }
    private void add(ClientServerObject object,String kind){
        String id=object.getObjectKeyAsString();targets.put(id,object);
        snapshots.put(id,general.expectedState(id));
    }
    private Map<String,Object> describe(ClientServerObject object,String kind)throws Exception { return general.describe(object); }
    /** Additional facts belong to the same canonical object/state, never a second action target. */
    static Map<String,Object> descriptorFields(ClientServerObject object)throws Exception {
        Map<String,Object> row=new LinkedHashMap<>();
        if(object instanceof MeshOperation)row.put("kind","mesh_operation");
        else if(object instanceof CustomMeshControl)row.put("kind","mesh_control");
        else if(object instanceof Report)row.put("kind","report");
        if(object instanceof MeshOperation) {
            MeshOperation op=(MeshOperation)object;
            row.put("inputs",objects(op.getInputGeometryObjects().getObjects()));
            row.put("input_query",String.valueOf(op.getInputGeometryObjects().getQuery()));
            row.put("outputs",objects(op.getOutputPartObjects()));
            row.put("dirty",op.isDirty());row.put("executable",op.isExecuteEnabled(false));
            row.put("native_dependent_operations",objects(op.getDependentOperations()));
            row.put("input_direction","upstream geometry consumed by this operation");
            row.put("output_direction","derived geometry produced by this operation");
            List<MeshOperation> upstream=new ArrayList<>(),downstream=new ArrayList<>();
            MeshOperationManager manager=op.getSimulation().has(MeshOperationManager.class);
            if(manager!=null)for(MeshOperation other:manager.getObjects())if(other!=op){
                if(!Collections.disjoint(op.getInputGeometryObjects().getObjects(),other.getOutputPartObjects()))upstream.add(other);
                if(!Collections.disjoint(other.getInputGeometryObjects().getObjects(),op.getOutputPartObjects()))downstream.add(other);
            }
            row.put("upstream_producer_operations",objects(upstream));row.put("downstream_consumer_operations",objects(downstream));
            row.put("execute_boolean_supported",op instanceof SubtractPartsOperation);
            row.put("execute_mesh_supported",op instanceof AutoMeshOperation);
            row.put("execute_supported",op instanceof AutoMeshOperation||op instanceof SubtractPartsOperation);
            row.put("execution_action",op instanceof AutoMeshOperation?"execute_mesh":op instanceof SubtractPartsOperation?"execute_boolean":"");
        }
        if(object instanceof CustomMeshControl){CustomMeshControl control=(CustomMeshControl)object;
            row.put("operation",control.getAutoMeshBase().toString());row.put("enabled",control.getEnableControl());
            row.put("selection",objects(control.getGeometryObjects().getObjects()));row.put("selection_query",String.valueOf(control.getGeometryObjects().getQuery()));}
        if(object instanceof Report){Report report=(Report)object;
            row.put("units",report.getUnits().getPresentationName());row.put("dimensions",report.getDimensions().toString());
            try{Object parts=object.getClass().getMethod("getParts").invoke(object);
                if(parts instanceof PartGroup){row.put("selection",objects(((PartGroup)parts).getObjects()));row.put("selection_query",String.valueOf(((PartGroup)parts).getQuery()));}}
            catch(NoSuchMethodException ignored){}
            if(report instanceof ExpressionReport)row.put("definition",((ExpressionReport)report).getDefinition());
            if(report instanceof VectorReport){VectorReport vector=(VectorReport)report;
                row.put("direction",vector.getDirection().getDefinition());row.put("coordinate_system",vector.getCoordinateSystem().getPresentationName());}
            if(report instanceof star.flow.MomentReport)row.put("origin",((star.flow.MomentReport)report).getOrigin().getDefinition());
        }
        return row;
    }
    private static List<Object> objects(Collection<?> objects){
        List<Object> result=new ArrayList<>();int count=0;
        for(Object raw:objects){if(++count>1000){result.add("选择集合超过1000项，已截断，不能认定为完整关联");break;}
            if(raw instanceof ClientServerObject){ClientServerObject obj=(ClientServerObject)raw;
                Map<String,Object> item=new LinkedHashMap<>();item.put("id",obj.getObjectKeyAsString());item.put("name",obj.getQualifiedName());
                if(obj instanceof Boundary) {
                    BoundaryPartSurfaceGroup group=((Boundary)obj).getPartSurfaceGroup();
                    item.put("part_surfaces",objects(group.getObjects()));
                    item.put("surface_query",String.valueOf(group.getQuery()));
                }
                result.add(item);
            }
        }return result;
    }
    String inspectGeometry(String query,int offset){return general.inspectGeometry(query,offset);}
    String geometryContext(){return general.geometryContext();}
    String inspectSection(String query,String axis,double plane,String projection){return general.inspectSection(query,axis,plane,projection);}
    String inspect(String query,int offset,boolean includeState){
        // One native ID has one descriptor and one state. Relation facts are
        // included in that descriptor, rather than appended as a conflicting view.
        return general.inspect(query,offset,includeState);
    }
    Map<String,Set<String>> completionTargets(Collection<String> ids){return general.completionTargets(ids);}
    boolean isObjectId(String id){return general.isObjectId(id);}
    boolean objectExists(String id){return general.objectExists(id);}
    Set<String> existingObjectIds(Collection<String> ids){return general.existingObjectIds(ids);}
    String actionIndex(){return general.actionIndex();}
    String actionHelp(String query){if("invoke_api".equals(query==null?"":query.trim()))return ConfigurationEngine.json(nativeApi.contract());return exactActionHelp(contract(),query);}
    String inspectApi(Map<?,?> request)throws Exception{general.refresh();return ConfigurationEngine.json(nativeApi.inspect(request));}
    void resetApiTask(){nativeApi.resetTask();}
    static String exactActionHelp(String contract,String query){
        String name=query==null?"":query.trim();if(name.equals("*"))return contract;
        Set<String> names=new TreeSet<>(SimulationActions.TYPES);names.addAll(Set.of("improve_mesh_quality","execute_mesh","create_sum_report","invoke_api"));
        if(!names.contains(name))return "没有此公开动作；请使用完整动作名，支持="+names;
        if(name.equals(RotorRotation.ACTION))return RotorRotation.HELP;
        if(name.equals(SurfaceFieldExport.ACTION))return SurfaceFieldExport.HELP;
        if(name.equals("run_solver"))return "run_solver: type,id=simulation_actions,expected_state,reason,steps=用户指定数量或目标步减当前迭代数；明确要求计算且未给数量时固定100步试算。可传 report_ids=[当前报告 ID] 读回末步载荷或其他指定报告的值和单位。一个请求执行一次；结果包含实际步数、末步残差与转静界面双侧面积匹配率。";
        if(name.equals("create_scene"))return "create_scene 必填顶层字段 type,id,expected_state,name,scene_type,reason。scene_type=geometry 显示 CAD/STL/包面外形，可随操作提供 selection_ids=[当前几何部件或表面ID] 并读回真实表面；mesh 显示网格，scalar 显示标量，vector 显示矢量。压力等标量场景创建后，用 configure_scalar_display 绑定场函数和选区。";
        if(name.equals("invoke_api"))return "invoke_api: use api_route to find the live manager for a new child type, or inspect api_bind with query=real ID, optional getter path, method and typed arguments to get the executable action, or use api_object/api_read for the real object_ref, matching readback and expected_state; invoke exact setter signature with arguments and expected_after. Full schema is available through action_help query=invoke_api. No lifecycle/mesh/solver bypass.";
        if(name.equals("repair_external_aero"))return SimulationActions.repairEntry()+"\n"+ExternalAeroWorkflow.contract();
        if(AerodynamicReports.supports(name))return AerodynamicReports.contract();
        if(PhysicsProfiles.supports(name))return PhysicsProfiles.contract();
        if(CadPartCreation.supports(name))return CadPartCreation.contract();
        if(FlowConditions.supports(name))return FlowConditions.contract();
        if(NativeGeometryRepair.supports(name))return NativeGeometryRepair.contract();
        if(ExternalAeroWorkflow.supports(name))return ExternalAeroWorkflow.contract();
        if(name.equals("improve_mesh_quality"))return SkewRepair.HELP;
        if(name.equals("execute_mesh"))return "execute_mesh: id=实际AutoMeshOperation ID,expected_state=该ID的最新状态,reason=原因；用户要求划网格、气动计算需要当前网格、或本轮刚修改了所属网格参数时调用；仅配置或禁止重划时不执行，干净操作默认跳过，仅明确重新/强制要求可force=true。不是simulation_actions目标，不运行求解。";
        if(name.equals("create_sum_report"))return "create_sum_report: name=新报告名,reports=[2..32个现有同量纲标量报告ID],expected_states=[对应各报告最新状态],reason=原因；不包含id或expected_state。";
        java.util.regex.Pattern start=java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}_])"+java.util.regex.Pattern.quote(name)+"\\s*[：:]");
        java.util.regex.Matcher match=start.matcher(contract);if(!match.find())return "此动作已注册，完整签名如下：\n"+contract;
        int begin=match.start(),end=contract.length();
        for(String other:names)if(!other.equals(name)){java.util.regex.Matcher next=java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}_])"+java.util.regex.Pattern.quote(other)+"\\s*[：:]").matcher(contract);if(next.find(match.end())&&next.start()<end)end=next.start();}
        return "公共字段：type=动作名,id=真实对象id,expected_state=该id最新状态,reason=原因；id与state令牌不可互换。\n"+contract.substring(begin,end).trim();
    }
    String contract(){return SimulationActions.contract()+"invoke_api 支持模型发现的工厂和属性。创建用 api_route(query=完整具体类型,new_child_name=名称)，属性用 api_bind。完整签名inspect action_help query=invoke_api；不得编写或运行任意Java，不绕过专用的创建/删除/网格/求解流程。"+"新增 actions 与 changes 不可混用；每轮只执行1个 action。可用 inspect scope=operations 查看报告定义、网格输入/局部控制和 expected_state。"
        +"actions:[{type:create_sum_report,name:新报告名,reports:[实际报告ID...],expected_states:[对应expected_state字符串...],reason:原因}] 创建已有同量纲标量报告的有符号总和；不同轴/参考点的力矩求和只代表各分报告标量之和，不是同一全局轴力矩，必须说明。"
        +SkewRepair.HELP+"\n"
        +"actions:[{type:execute_mesh,id:实际网格操作ID,expected_state:原样字符串,reason:原因}] 运行一个已存在的自动网格或包面操作。已要求划网格、气动计算所需网格、或本轮参数变更产生的待更新网格可执行，遵守仅配置和禁止重划的指令；目标不明确时结合上一轮实际修改对象，仍不明确则询问，不运行全部操作。可隐含执行STAR依赖，不自动运行求解器。干净网格默认跳过；只有用户明确强制/重新/重划时可给force=true。";}
    private Map<?,?> combineRotations(List<?> sequence,String goal)throws Exception{
        if(sequence.size()>32 || !sequence.stream().allMatch(a->a instanceof Map<?,?> m && RotorRotation.ACTION.equals(m.get("type"))))
            throw new IOException("不同的修改需分阶段执行。先提交第一项，收到保存回执后按当前 SIM 状态继续。");
        Map<?,?> first=(Map<?,?>)sequence.get(0);Set<String> members=new LinkedHashSet<>();
        general.refresh();
        for(var item:sequence){
            Map<?,?> action=(Map<?,?>)item;
            for(String key:List.of("axis_lab","angle_deg","pivot","point_m"))
                if(!Objects.equals(first.get(key),action.get(key)))throw new IOException("桨组旋转参数不同，请分阶段处理。");
            general.validate(action,goal);
            for(String id:general.rotorRotation(action).ids())if(!members.add(id))throw new IOException("选区重叠，同一转子不能重复叠加相对旋转。");
        }
        var combined=new LinkedHashMap<Object,Object>(first);combined.put("region_ids",List.copyOf(members));combined.put("scope","subset");return combined;
    }
    /** Accept equivalent structured chat output without inventing target IDs or replacing state tokens. */
    static Map<?,?> unpackAction(Map<?,?> input)throws IOException {
        if(!input.containsKey("parameters") && !(input.get("target") instanceof Map<?,?>))return input;
        var action=new LinkedHashMap<Object,Object>(input);
        for(String wrapper:List.of("target","parameters")){
            if(!input.containsKey(wrapper))continue;
            if(!(input.get(wrapper) instanceof Map<?,?> fields))throw new IOException("操作的目标或参数格式有误，需要对象。");
            action.remove(wrapper);
            for(var entry:fields.entrySet()){
                if(!(entry.getKey() instanceof String name))throw new IOException("操作参数需要字段名。");
                boolean identity=name.equals("id")||name.equals("expected_state");
                if(identity!=wrapper.equals("target") || Set.of("type","reason","target","parameters").contains(name))
                    throw new IOException("操作把目标标识和参数写在了错误的位置。");
                if(action.containsKey(name) && !Objects.equals(action.get(name),entry.getValue()))
                    throw new IOException("同一操作给出了两种不同的目标、状态或参数值。");
                action.put(name,entry.getValue());
            }
        }
        return action;
    }

    Map<?,?> action(String response,String goal)throws Exception {
        currentGoal=goal;
        Object parsed=CodexAssistant.parseJson(CodexAssistant.planJson(response));
        if(!(parsed instanceof Map))throw new IOException("方案必须是对象");Map<?,?> plan=(Map<?,?>)parsed;
        Object raw=plan.get("actions");if(raw==null || raw instanceof List && ((List<?>)raw).isEmpty())return null;
        if(!(raw instanceof List<?> sequence) || sequence.isEmpty() || !(sequence.get(0) instanceof Map<?,?>))throw new IOException("actions 需要操作对象列表");
        if(sequence.size()>1)raw=List.of(combineRotations(sequence,goal));
        if(plan.get("changes") instanceof List && !((List<?>)plan.get("changes")).isEmpty())throw new IOException("配置修改和操作分阶段执行");
        Map<?,?> action=nativeApi.materialize(unpackAction((Map<?,?>)((List<?>)raw).get(0)));
        if("execute_mesh_operation".equals(action.get("type")))action=resolveMeshExecutionAlias(action);
        String type=String.valueOf(action.get("type"));
        if(type.equals("configure_surface_size") || type.equals("create_mesh_control") && "surface".equals(action.get("control_type")))
            action=surfacePatch(action,goal);
        if (!action.containsKey("reason") && plan.get("explanation") instanceof String explanation && !explanation.isBlank()) {
            Map<Object,Object> explained = new LinkedHashMap<>(action);
            explained.put("reason", explanation);
            action = explained;
        }
        if(!(action.get("reason") instanceof String) || action.get("reason").toString().isBlank())throw new IOException("需要操作原因");
        if(type.equals("run_solver") && !action.containsKey("steps")){
            int budget=SimulationActions.requestedSolverSteps(goal,sim.getSimulationIterator().getCurrentIteration());
            if(budget>0){
                var bounded=new LinkedHashMap<Object,Object>(action);
                bounded.put("steps",budget);
                action=bounded;
            }
        }
        if(ExternalAeroWorkflow.supports(type)){
            action=ExternalAeroWorkflow.resolveSymmetry(sim,action,goal);
            Double targetYplus=RecommendationContext.yplus(CodexAssistant.completionScope(goal));
            if(targetYplus!=null){
                if(action.containsKey("target_yplus") && (!(action.get("target_yplus") instanceof Number proposed)
                        || Math.abs(proposed.doubleValue()-targetYplus)>1e-9))
                    throw new IOException("请按本轮用户给定的近壁目标填写 target_yplus="+targetYplus);
                if(!action.containsKey("target_yplus")){
                    var resolved=new LinkedHashMap<Object,Object>(action);
                    resolved.put("target_yplus",targetYplus);
                    action=resolved;
                }
            }
        }
        if(ExternalAeroWorkflow.supports(type)) action=AeroIncidence.resolve(separateMeshScale(action,goal),goal);
        if(type.equals("import_cad_model") || type.equals("import_cad")) action=completeCadImport(action,goal);
        if(type.equals("invoke_api")){general.refresh();nativeApi.validate(action,goal);return action;}
        if(SimulationActions.TYPES.contains(type)){
            // Registry metadata and executable targets share one canonical descriptor.
            // Validate the submitted snapshot against live native state before normalization.
            ClientServerObject obj=targets.get(action.get("id"));
            if(obj!=null && Objects.equals(snapshots.get(action.get("id")), action.get("expected_state"))){
                String kind=obj instanceof MeshOperation?"mesh_operation":obj instanceof Report?"report":"mesh_control";
                verify(obj,action.get("expected_state"),kind);
                Map<String,Object> normalized=new LinkedHashMap<>();for(Map.Entry<?,?> e:action.entrySet())normalized.put(String.valueOf(e.getKey()),e.getValue());
                normalized.put("expected_state",general.expectedState(String.valueOf(action.get("id"))));
                general.validate(normalized,goal);return normalized;
            }
            general.validate(action,goal);return action;
        }
        if(type.equals("improve_mesh_quality")){
            if(!SkewRepair.requested(goal) || SkewRepair.locked(goal))throw new IOException("当前目标未授权改善网格或要求保留网格策略。");
            ClientServerObject obj=targets.get(action.get("id"));
            if(!(obj instanceof AutoMeshOperation mesh) || mesh.isDirty())throw new IOException("请选择已经生成且未过期的体网格操作。");
            verify(obj,action.get("expected_state"),"mesh_operation");
            return action;
        }
        if(type.equals("execute_mesh")){
            boolean scopedUpdate=savedMeshOwners.contains(String.valueOf(action.get("id")));
            if(EngineeringIntent.meshForbidden(goal)||(!meshRequested(goal)&&!scopedUpdate&&!EngineeringIntent.aeroCalculationRequested(goal)))
                throw new IOException("当前任务没有要求生成此网格，此操作也不属于本轮修改的网格参数。");
            if(!meshRequested(goal)&&!scopedUpdate && EngineeringIntent.aeroCalculationRequested(goal)){
                var manager=sim.has(MeshOperationManager.class);
                if(manager==null || manager.getObjects().stream().filter(AutoMeshOperation.class::isInstance).count()!=1)
                    throw new IOException("存在多条网格操作，请从本次计算目标确认所属网格，不能重划无关操作。");
            }
            ClientServerObject obj=targets.get(action.get("id"));
            if(!(obj instanceof AutoMeshOperation))throw new IOException("只能执行目录内已存在的自动网格/包面操作");
            if(Boolean.TRUE.equals(action.get("force"))&&!goal.matches("(?is).*(强制|重新|重划|force|rebuild).*"))throw new IOException("force重划需要用户明确要求");
            verify(obj,action.get("expected_state"),"mesh_operation");MeshOperation op=(MeshOperation)obj;
            if(op.hasEmptyInput() || (op.isDirty()&&!op.isExecuteEnabled(false)))throw new IOException("网格操作输入为空或当前不可执行");
        }else if(type.equals("create_sum_report")){
            if(!(action.get("name") instanceof String) || !action.get("name").toString().matches("[\\p{L}_][\\p{L}\\p{N}_ .-]{0,79}"))throw new IOException("报告名无效");
            for(Report r:sim.getReportManager().getObjects())if(r.getPresentationName().equals(action.get("name")))throw new IOException("同名报告已存在，不覆盖");
            Object ids=action.get("reports"),states=action.get("expected_states");
            if(!(ids instanceof List) || ((List<?>)ids).size()<2 || ((List<?>)ids).size()>32 || !(states instanceof List) || ((List<?>)states).size()!=((List<?>)ids).size())throw new IOException("需要2至32个分报告及其状态");
            Set<Object> unique=new HashSet<>();Dimensions dimensions=null;
            for(int i=0;i<((List<?>)ids).size();i++){Object id=((List<?>)ids).get(i);ClientServerObject obj=targets.get(id);
                if(!(obj instanceof Report) || !unique.add(id))throw new IOException("分报告不存在或重复");
                Report r=(Report)obj;verify(r,((List<?>)states).get(i),"report");
                if(r.getTypeAsEnum()!=FieldFunctionTypeOption.Type.SCALAR)throw new IOException("只能合计标量报告");
                if(dimensions!=null && !dimensions.equals(r.getDimensions()))throw new IOException("分报告量纲不一致，不能相加");dimensions=r.getDimensions();
            }
        }else throw new IOException("不支持的操作："+type);
        return action;
    }
    private Map<?,?> resolveMeshExecutionAlias(Map<?,?> action)throws IOException {
        var corrected=new LinkedHashMap<Object,Object>(action);
        corrected.put("type","execute_mesh");
        renameField(corrected,"operation_id","id");
        if(corrected.get("id")==null||"simulation_actions".equals(corrected.get("id"))){
            var candidates=targets.values().stream().filter(AutoMeshOperation.class::isInstance).toList();
            var edited=candidates.stream().filter(op->savedMeshOwners.contains(op.getObjectKeyAsString())).toList();
            if(edited.size()==1)candidates=edited;
            if(candidates.size()!=1)throw new IOException("请从 operations 选择要更新的自动网格操作，用 execute_mesh 及该操作的 id、expected_state。");
            String id=candidates.get(0).getObjectKeyAsString();
            corrected.put("id",id);corrected.put("expected_state",snapshots.get(id));
        }
        return corrected;
    }
    private static void renameField(Map<Object,Object> action,String oldKey,String newKey)throws IOException {
        if(!action.containsKey(oldKey))return;
        Object value=action.remove(oldKey);
        if(action.containsKey(newKey)&&!Objects.equals(action.get(newKey),value))
            throw new IOException("同一参数 "+newKey+" 有两个不同的值。");
        action.put(newKey,value);
    }
    static Map<?,?> surfacePatch(Map<?,?> plan,String goal)throws IOException {
        var action=new LinkedHashMap<Object,Object>(plan);
        renameField(action,"target_size_m","target_m");
        renameField(action,"minimum_size_m","min_m");
        renameField(action,"min_size_m","min_m");
        if(!action.containsKey("min_m")&&!action.containsKey("target_m"))return action;
        var directives=CodexAssistant.goalDirectives(goal);
        for(int i=directives.size()-1;i>=0;i--){
            String text=directives.get(i).toLowerCase(Locale.ROOT);
            boolean target=false,minimum=false,keepTarget=false,keepMinimum=false;
            for(String clause:text.split("[，。；;,.\\n](?![0-9])|\\band\\b|并(?:且)?|同时|(?<=\\p{IsHan})其余|(?<=\\p{IsHan})其他")){
                boolean t=clause.matches("(?s).*(?:目标(?:尺寸|大小|网格)?|target(?:_size)?(?:_m)?).*");
                boolean m=clause.matches("(?s).*(?:最小|minimum|min(?:_size)?_m).*");
                boolean keep=clause.matches("(?is).*(?:不变|不动|不调整|不修改|保持原|保留(?:原|现有|当前|既有|目标|最小)|原样|沿用|unchanged|leave .*as is|keep (?:the )?(?:current|existing|original)).*");
                if(t&&m && keep)continue; // A mixed clause needs finer attribution than a global keep rule.
                if(keep){keepTarget|=t;keepMinimum|=m;}
                else{target|=t;minimum|=m;}
            }
            if(!target&&!minimum&&!keepTarget&&!keepMinimum)continue;
            if(keepMinimum||target&&!minimum)action.remove("min_m");
            if(keepTarget||minimum&&!target)action.remove("target_m");
            if(!action.containsKey("target_m")&&!action.containsKey("min_m"))
                throw new IOException("方案只包含应保留的表面尺寸。请仅提供用户要修改的目标尺寸 target_m 或最小尺寸 min_m。");
            break;
        }
        return action;
    }
    static Map<?,?> separateMeshScale(Map<?,?> action,String goal){
        if(!(action.get("base_size_m") instanceof Number mesh) || !(action.get("reference_length_m") instanceof Number ref)
                || Double.compare(mesh.doubleValue(),ref.doubleValue())!=0)return action;
        if(goal!=null && (RecommendationContext.reference(goal)!=null
                || goal.matches("(?is).*(?:基准尺寸.{0,12}(?:作|为|等于).{0,6}参考|参考(?:长度|弦长).{0,8}(?:等于|取|用).{0,6}基准尺寸|reference length.{0,12}(?:equal|same|use).{0,10}base size).*")))return action;
        var measured=new LinkedHashMap<>(action);
        measured.remove("reference_length_m"); // The native workflow measures the body in the requested flow direction.
        return measured;
    }
    private void verify(ClientServerObject obj,Object expected,String kind)throws Exception {
        if(general.currentState(obj.getObjectKeyAsString(),expected))return;
        String fresh=ConfigurationEngine.stateToken(describe(obj,kind));
        if(!(expected instanceof String) || !expected.equals(snapshots.get(obj.getObjectKeyAsString())) || !expected.equals(fresh))throw new IOException("对象定义/选择已变化，或状态来自其他对象："+general.stateMismatch(obj.getObjectKeyAsString(),expected)+"；workflow_live_expected_state="+fresh+"；重新读取此对象后选择同一目录视图的状态");
    }
    static Set<String> cadPaths(String goal) {
        java.util.regex.Matcher match=java.util.regex.Pattern.compile(
            "(?i)(?:^|[\\s`'\"“（(])((?:/|[A-Z]:[\\\\/])[^\\n\\r`'\"，。；]*?\\.(?:step|stp|iges|igs))(?=$|[\\s`'\"，。；、,;）):])").matcher(goal);
        Set<String> paths=new LinkedHashSet<>();
        while(match.find())paths.add(match.group(1));
        return paths;
    }
    private static Map<?,?> completeCadImport(Map<?,?> action,String goal) {
        Map<Object,Object> fields=new LinkedHashMap<>(action);
        if (!fields.containsKey("path") && fields.get("reason") instanceof String reason) {
            // Recover only a single literal absolute CAD path stated by both the user
            // and the model. Never enumerate files or select among several candidates.
            Set<String> paths=cadPaths(goal);
            if(paths.size()==1 && reason.contains(paths.iterator().next())) fields.put("path",paths.iterator().next());
        }
        if ("import_cad_model".equals(fields.get("type")) && !fields.containsKey("name") && fields.get("path") instanceof String path) {
            String stem=java.nio.file.Path.of(path).getFileName().toString().replaceFirst("(?i)\\.(?:step|stp|iges|igs)$","");
            if(stem.matches("[\\p{L}_][\\p{L}\\p{N}_ .-]{0,79}")) fields.put("name",stem);
        }
        return fields;
    }

    RotorRotation rotorRotation(Map<?,?> plan)throws IOException{return general.rotorRotation(plan);}
    RotorGroup rotorGroup(Map<?,?> plan)throws IOException{return general.rotorGroup(plan);}
    String objectName(Object id){if(String.valueOf(id).startsWith("api:"))return "当前仿真扩展对象";ClientServerObject o=targets.get(id);return o==null?general.objectName(id):o.getPresentationName();}
    String preview(Map<?,?> action){
        if("invoke_api".equals(action.get("type")))return "扩展接口修改当前仿真对象："+action.get("method")+"；修改依据："+action.get("reason");
        if(SimulationActions.TYPES.contains(action.get("type")))return general.preview(action);
        if(action.get("type").equals("improve_mesh_quality"))return "定位高偏斜单元，试改目标网格并比较质量。";
        if(action.get("type").equals("execute_mesh"))return "执行网格："+targets.get(action.get("id")).getPresentationName()+"\n"+action.get("reason")+"\n将重新生成网格，可能执行依赖操作；不会启动求解。";
        List<String> names=new ArrayList<>();for(Object id:(List<?>)action.get("reports"))names.add(targets.get(id).getPresentationName());
        return "创建报告 "+action.get("name")+" = "+String.join(" + ",names)+"\n"+action.get("reason");
    }
    Map<String,Object> exportSurface(Map<?,?> action, java.nio.file.Path reports) throws Exception {
        general.validate(action,currentGoal);
        return SurfaceFieldExport.execute(sim, (Boundary)general.rootObjects().get(action.get("id")), action, reports);
    }
    Map<String,Object> execute(Map<?,?> action)throws Exception {
        if(stopRequested)throw new IOException("操作已取消，未派发新的写入。");
        if("invoke_api".equals(action.get("type"))){general.refresh();return nativeApi.execute(action,currentGoal);}
        if("run_solver".equals(action.get("type"))){
            var reports=SolverDiagnostics.requestedReports(sim,action,CodexAssistant.completionScope(currentGoal));
            boolean trial=SimulationActions.defaultTrialRequested(currentGoal,sim.getSimulationIterator().getCurrentIteration());
            var result=general.execute(action);
            result.put("default_trial",trial);
            result.put("report_values",SolverDiagnostics.reportValues(reports));
            return result;
        }
        if(ExternalAeroWorkflow.supports(String.valueOf(action.get("type"))))
            return ExternalAeroWorkflow.execute(sim,action,sim,general.progress.get(),currentGoal);
        if(SimulationActions.TYPES.contains(action.get("type")))return general.execute(action);
        if("improve_mesh_quality".equals(action.get("type"))){
            var mesh=(AutoMeshOperation)targets.get(action.get("id"));
            runningMesh=mesh;
            try {
                return Map.of("mesh_id",mesh.getObjectKeyAsString(),"quality_snapshot",
                    SkewRepair.afterMesh(sim,mesh,null,null,currentGoal,general.progress.get(),()->stopRequested));
            } finally { runningMesh=null; }
        }
        if(action.get("type").equals("execute_mesh")){
            MeshOperation op=(MeshOperation)targets.get(action.get("id"));if(stopRequested)throw new IOException("操作已取消");runningMesh=op;
            try{if(!op.isDirty()&&!Boolean.TRUE.equals(action.get("force")))return Map.of("skipped",true,"operation",op.getPresentationName(),"validation","网格已是最新，跳过重复重划；如需强制重新计算请明确要求");
                var notify=general.progress.get();
                notify.accept("STAR 正在生成网格："+op.getPresentationName());
                op.execute();sim.getServer().getClientNotifyHandler().processCommandQueue(true);
                if(stopRequested)throw new IOException("网格操作已请求停止，请检查当前网格状态");
                if(op.isDirty())throw new IOException("执行后网格操作仍需更新，未确认生成完成");
                Map<String,Object> receipt=new LinkedHashMap<>(Map.of("operation",op.getPresentationName(),"dirty",op.isDirty(),"validation","STAR操作完成且已非过期；未验证工程网格质量"));
                try{Object rep=sim.getRepresentationManager().getObject("Volume Mesh");if(rep instanceof FvRepresentation)receipt.put("cell_count",((FvRepresentation)rep).getCellCount());}catch(RuntimeException ignored){}
                String axis=RecommendationContext.symmetryAxis(currentGoal);Double plane=axis.isEmpty()?null:RecommendationContext.symmetryPlane(currentGoal,axis);
                notify.accept("网格已生成，正在读取单元数和质量。" );
                var measured=SkewRepair.afterMesh(sim,(AutoMeshOperation)op,axis.isEmpty()?null:axis,plane,currentGoal,notify,()->stopRequested);
                receipt.put("quality_snapshot",measured);
                if(measured.containsKey("cell_count"))receipt.put("cell_count",measured.get("cell_count"));
                return receipt;
            }finally{runningMesh=null;}
        }
        List<?> ids=(List<?>)action.get("reports");Report first=(Report)targets.get(ids.get(0));
        List<String> terms=new ArrayList<>();for(Object id:ids)terms.add(((Report)targets.get(id)).getReferenceString());
        String definition=String.join(" + ",terms);
        ExpressionReport report=sim.getReportManager().createReport(ExpressionReport.class);
        report.setPresentationName(action.get("name").toString());report.setDimensions(first.getDimensions());report.setUnits(first.getUnits());report.setDefinition(definition);
        if(!definition.equals(report.getDefinition()) || !report.getPresentationName().equals(action.get("name")))throw new IOException("新报告读回不一致");
        return new LinkedHashMap<>(Map.of("report",report.getPresentationName(),"definition",report.getDefinition(),"unit",report.getUnits().getPresentationName(),"validation","定义已读回；未运行求解，不代表已有有效数值"));
    }
    boolean solverConsumed(){return general.solverConsumed();}
    void resetStop(boolean carryConsumedRun){stopRequested=false;general.reset(carryConsumedRun);}
    boolean abort(){stopRequested=true;if(general.abort())return true;MeshOperation op=runningMesh;if(op==null)return false;op.abortMeshGeneration();return true;}
}
