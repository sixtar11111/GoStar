package local.starccm.assistant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import star.common.Simulation;
import star.meshing.AutoMeshOperation;
import star.meshing.MeshOperationManager;
import star.meshing.SurfaceCurvature;
import star.resurfacer.ResurfacerAutoMesher;
import star.resurfacer.SurfaceGrowthRate;
import star.prismmesher.PrismAutoMesher;

/** Compare a bounded native mesher trial on a fresh, uniquely owned volume mesh. */
final class SkewRepair {
    static final String HELP="improve_mesh_quality: 当前已有干净体网格，用户要求改善质量或修复高偏斜时，调用此动作一次。id=现有AutoMeshOperation ID，expected_state=该ID最新状态，reason=依据。定位、有限试改、重划和复核由同一动作完成。";
    private SkewRepair() {}
    static boolean requested(String goal){
        return goal!=null && goal.matches("(?is).*(改善|改进|修整|修复|优化|降低|消除|improv|repair|reduce|optimi[sz]).*");
    }
    static boolean locked(String goal){
        return goal!=null && (EngineeringIntent.meshForbidden(goal) || goal.matches("(?is).*((?:不要|禁止|跳过|无需|不允许)(?:自动)?(?:改善|优化|试改|修整)|(?:只|仅)(?:生成|划分|划|重划)(?:一次|一遍)|no automatic (?:repair|refinement)|single meshing pass|保持(?:当前|原有|现有)?网格(?:参数|策略)不变|固定网格策略|不(?:得|要)?(?:更改|改变|修改|调整)网格(?:参数|策略)|只(?:读|检查)|仅(?:检查|测量)|inspect.only|fixed.mesh.strategy|do not (?:alter|change) mesh).*"));
    }
    static Map<String,Object> afterMesh(Simulation sim,AutoMeshOperation op,String axis,Double plane,String goal,
                                         Consumer<String> notify, BooleanSupplier cancelled)throws Exception {
        var before=MeshQualitySnapshot.inspect(sim,axis,plane);
        double max=MeshTrialQuality.metric(before,"SkewnessAngle","max");
        if(!Double.isFinite(max)||max<(requested(goal)?90:120))return before;
        var trial=new LinkedHashMap<String,Object>();
        before.put("quality_improvement",trial);
        trial.put("before",MeshTrialQuality.values(before));
        trial.put("locations_before",before.get("skew_cells"));
        trial.put("status","skipped");
        if(locked(goal)){trial.put("reason","用户要求保留网格设置或仅检查");return before;}
        if(!MeshTrialQuality.comparable(before)){trial.put("reason","缺少可比较的体网格或首层覆盖读数，或已有几何异常");return before;}
        var regions=sim.getRegionManager().getRegions();
        if(op.isDirty()||regions.size()!=1||sim.get(MeshOperationManager.class).getObjects().stream()
                .filter(AutoMeshOperation.class::isInstance).count()!=1
                || Collections.disjoint(regions.iterator().next().getPartGroup().getObjects(),op.getInputGeometryObjects().getObjects())){
            trial.put("reason","未能将异常单元唯一归属到当前网格操作");return before;
        }
        if(sim.getSimulationIterator().getCurrentIteration()>0){
            trial.put("reason","当前网格已有迭代结果");return before;
        }
        var surface=op.getMeshers().hasMesher(ResurfacerAutoMesher.class);
        long count=MeshTrialQuality.count(before,"at_least_90");
        if(!op.hasPrismMesher()||count<=0||count!=MeshTrialQuality.count(before,"prism_count")){
            trial.put("reason","高偏斜单元未全部定位到棱柱层");return before;
        }
        if(surface==null){trial.put("reason","当前操作没有表面重划器");return before;}
        var local=SkewRefinement.plan(op,regions.iterator().next(),before);
        boolean fixedCurve=goal!=null && goal.matches("(?is).*(曲率.{0,20}(?:不变|保持|固定|[0-9])|(?:固定|保留|保持).{0,10}曲率|curvature_points|curvature.{0,20}(?:fixed|unchanged|[0-9])).*");
        var curvature=op.getDefaultValues().has(SurfaceCurvature.class);
        double original=curvature==null?0:curvature.getNumPointsAroundCircle();
        double proposed=Math.min(60,Math.ceil(original*1.5));
        if(local==null && (fixedCurve||!surface.getDoCurvatureRefinement()||original<=0||proposed<=original)){
            trial.put("reason","未找到可单独加密的壁面热点，当前曲率设置也不适合试改");return before;
        }
        var prism=op.getMeshers().hasMesher(PrismAutoMesher.class);
        if(prism==null){trial.put("reason","当前原生棱柱网格器不支持此调整");return before;}
        double oldCutoff=prism.getMinimumThickness();
        boolean changeCutoff=local==null && oldCutoff==10 && (goal==null||!goal.matches("(?is).*(?:棱柱.{0,10}回缩|最小厚度百分比|minimum thickness|retraction limit).*"));
        if(cancelled.getAsBoolean())throw new IOException("网格改善已取消");
        Path active=Path.of(sim.getSessionPath()).toAbsolutePath();
        if(!Files.isRegularFile(active)){trial.put("reason","当前 SIM 暂无可恢复的本地文件");return before;}
        Path reports=active.resolveSibling(active.getFileName()+".ai-reports");
        Files.createDirectories(reports);
        Path backup=reports.resolve("quality-before-"+java.util.UUID.randomUUID()+".sim");
        sim.saveState(active.toString());
        Files.copy(active,backup);
        trial.put("recovery_file",backup.toString());
        String strategy=local!=null?String.format(Locale.ROOT,"热点局部表面目标尺寸 %.6g → %.6g m",2*local.target,local.target)
            :String.format(Locale.ROOT,"表面曲率每圆 %.0f → %.0f 点",original,proposed);
        trial.put("strategy",strategy+(changeCutoff?"，棱柱最小保留厚度阈值 10% → 1%":""));
        if(local!=null)trial.put("local_bounds",Map.of("centre_lab_m",local.centre,"half_extent_m",local.halfExtent,"surface_target_m",local.target));
        notify.accept("已定位棱柱层高偏斜单元，正在试改并重划网格。");
        var attempts=new ArrayList<Map<String,Object>>();
        trial.put("attempts",attempts);
        SkewRefinement coveragePatch=null;
        boolean retryTransition=false;
        try {
            if(local!=null)local.apply(sim,op);else curvature.setNumPointsAroundCircle(proposed);
            if(changeCutoff)prism.setMinimumThickness(1);
            if(changeCutoff && prism.getMinimumThickness()!=1)throw new IOException("棱柱最小保留厚度阈值读回不一致");
            generate(sim,op,cancelled);
            var candidate=MeshQualitySnapshot.inspect(sim,axis,plane);
            if(local!=null && !MeshTrialQuality.accept(before,candidate)){
                coveragePatch=local.uncovered(before,candidate);
                if(coveragePatch!=null){
                    trial.put("first_attempt",MeshTrialQuality.values(candidate));
                    record(attempts,strategy,before,candidate);
                    trial.put("coverage_bounds",coveragePatch.bounds());
                    notify.accept("原偏斜热点已消除，正在对首层缺失的小片壁面补充局部加密。");
                    coveragePatch.apply(sim,op);
                    generate(sim,op,cancelled);
                    candidate=MeshQualitySnapshot.inspect(sim,axis,plane);
                    trial.put("strategy",strategy+"，并在失去首层覆盖的位置补充局部表面加密");
                }
            }
            record(attempts,trial.get("strategy").toString(),before,candidate);
            trial.put("candidate",MeshTrialQuality.values(candidate));
            if(MeshTrialQuality.accept(before,candidate)){
                trial.put("status","accepted");candidate.put("quality_improvement",trial);return candidate;
            }
            trial.put("reason",MeshTrialQuality.rejection(before,candidate));
            retryTransition=local!=null && MeshTrialQuality.comparable(candidate);
            if(MeshTrialQuality.comparable(candidate) && MeshTrialQuality.metric(candidate,"SkewnessAngle","max")<max-1
                    && MeshTrialQuality.count(candidate,"at_least_120")<=MeshTrialQuality.count(before,"at_least_120")){
                Path alternative=reports.resolve("quality-candidate-"+java.util.UUID.randomUUID()+".sim");
                sim.saveState(alternative.toString());
                trial.put("alternative_file",alternative.toString());
            }
        }catch(Exception failure){
            trial.put("reason","候选网格失败："+failure.getMessage());
        }
        if(changeCutoff)prism.setMinimumThickness(oldCutoff);
        if(coveragePatch!=null)coveragePatch.undo(sim);
        if(local!=null)local.undo(sim);else curvature.setNumPointsAroundCircle(original);
        if(cancelled.getAsBoolean())throw new IOException("网格改善已取消，可恢复改善前 SIM："+backup);
        // Start the independent transition trial from the original controls (no intervening remesh).
        // Keep prism thicknesses, body geometry and any explicit transition settings intact.
        var growth=op.getDefaultValues().has(SurfaceGrowthRate.class);
        boolean growthLocked=goal!=null && goal.matches("(?is).*(?:表面增长率|surface.growth|表面增长因子).*");
        boolean localOnly=goal!=null && goal.matches("(?is).*(?:(?:仅|只|只允许|只能)(?:用|做|进行)?局部|local.only|only local).*");
        double nextCurve=Math.min(72,Math.ceil(original*3));
        if(retryTransition && !localOnly && !fixedCurve && !growthLocked && surface.getDoCurvatureRefinement()
                && curvature!=null && original>0 && nextCurve>original && growth!=null){
            double oldGrowth=growth.getGrowthRate(), nextGrowth=Math.min(oldGrowth,1.2);
            var oldMode=growth.getGrowthRateOption();
            boolean reduceGrowth=Double.isFinite(oldGrowth) && oldGrowth>nextGrowth;
            String transition=String.format(Locale.ROOT,"表面曲率每圆 %.0f → %.0f 点",original,nextCurve)
                +(reduceGrowth?String.format(Locale.ROOT,"，表面增长率 %.3g → %.3g",oldGrowth,nextGrowth):"");
            notify.accept("局部加密未通过比较，已移除该控制。正在调整曲率采样与表面过渡，并重新测量。");
            boolean accepted=false;
            try{
                curvature.setNumPointsAroundCircle(nextCurve);
                if(reduceGrowth){
                    growth.setGrowthRateOption(SurfaceGrowthRate.GrowthRateOption.USER_SPECIFIED);
                    growth.setGrowthRate(nextGrowth);
                }
                sim.getServer().getClientNotifyHandler().processCommandQueue(true);
                if(curvature.getNumPointsAroundCircle()!=nextCurve || reduceGrowth && Math.abs(growth.getGrowthRate()-nextGrowth)>1e-8)
                    throw new IOException("候选曲率或表面增长率读回不一致");
                generate(sim,op,cancelled);
                var candidate=MeshQualitySnapshot.inspect(sim,axis,plane);
                record(attempts,transition,before,candidate);
                trial.put("candidate",MeshTrialQuality.values(candidate));trial.put("strategy",transition);
                accepted=MeshTrialQuality.accept(before,candidate);
                if(accepted){
                    trial.remove("reason");trial.put("status","accepted");candidate.put("quality_improvement",trial);return candidate;
                }
                trial.put("reason",MeshTrialQuality.rejection(before,candidate));
            }catch(Exception failure){
                trial.put("reason","表面过渡候选失败："+failure.getMessage());
                attempts.add(Map.of("strategy",transition,"status","failed","reason",trial.get("reason")));
            }finally{
                if(!accepted){
                    curvature.setNumPointsAroundCircle(original);
                    if(reduceGrowth){
                        growth.setGrowthRate(oldGrowth);
                        growth.setGrowthRateOption(oldMode);
                    }
                }
            }
            if(cancelled.getAsBoolean())throw new IOException("网格改善已取消，可恢复改善前 SIM："+backup);
        }
        notify.accept("候选未通过比较，正在按原参数重划并复核。");
        try {
            generate(sim,op,cancelled);
            var restored=MeshQualitySnapshot.inspect(sim,axis,plane);
            if(!MeshTrialQuality.retains(before,restored))throw new IOException("按原参数重划的结果未保持原始质量，请使用已保存的原始体网格");
            trial.put("status","restored_settings");trial.put("restored",MeshTrialQuality.values(restored));
            restored.put("quality_improvement",trial);return restored;
        }catch(Exception e){throw new IOException("原网格参数已恢复，需打开改善前 SIM："+backup+
                (trial.containsKey("alternative_file")?"。独立候选 SIM："+trial.get("alternative_file"):""),e);}
    }
    private static void record(List<Map<String,Object>> attempts,String strategy,Map<?,?> before,Map<?,?> after){
        var entry=new LinkedHashMap<String,Object>();
        boolean passed=MeshTrialQuality.accept(before,after);
        entry.put("strategy",strategy);entry.put("quality",MeshTrialQuality.values(after));
        entry.put("status",passed?"accepted":"rejected");
        if(!passed)entry.put("reason",MeshTrialQuality.rejection(before,after));
        attempts.add(entry);
    }
    private static void generate(Simulation sim,AutoMeshOperation op,BooleanSupplier cancelled)throws IOException{
        if(cancelled.getAsBoolean())throw new IOException("操作已取消");
        op.execute();sim.getServer().getClientNotifyHandler().processCommandQueue(true);
        if(cancelled.getAsBoolean()||op.isDirty())throw new IOException("重划未完成");
    }
}
