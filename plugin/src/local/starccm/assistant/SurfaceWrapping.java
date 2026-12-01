package local.starccm.assistant;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import star.common.*;
import star.meshing.*;
import star.resurfacer.ResurfacerAutoMesher;
import star.surfacewrapper.*;

/** Prepare an independent exterior from a faceted part. Measurements refer to the named STAR representation. */
final class SurfaceWrapping {
    static final String ACTION = "create_surface_wrapper";
    static final String HELP = ACTION + ": id=one source MeshPart (import STL first, with units), expected_state, name=unique operation name, target_m and min_m=positive absolute surface sizes, execute=true to wrap now or false to only prepare the operations. An independent exterior output preserves the original part. Optional remesh=true (default) adds a surface-only remesher. Optional gap_closure_m closes gaps of this size; use 0 or omit for no gap closure. Do not combine moving and stationary surfaces. No region, volume mesh, or solver changes.";
    static final String RUN = "execute_surface_wrapper";
    static final String RUN_HELP = RUN + ": id=existing external Surface Wrapper operation, expected_state. A unique dedicated downstream surface remesher is included automatically. Set remesh=false for the wrapper alone, or finish_id to choose among surface-only remeshers. Only pending stages execute; return measured representations.";
    static final List<String> RECEIPT_FIELDS = List.of("input_id","output_id","output_name","source_triangles","cap_triangles","projected_cap_area_m2","boundary_edges","wrapper_id",
        "target_m","min_m","gap_closure_m","surface_executed","surface_remesh","input_surface","wrapped_closed",
        "wrapped_manifold","source_closed","shape_comparison","planar_end_openings","original_part_id","original_area_m2","area_change_from_original_percent","area_change_percent","geometry_review","wrapped_surface","surface_remesher_id","surface_description_id","remeshed_surface");
    private final Simulation sim;
    private final MeshPart source;
    private final String name;
    private final double target, minimum, gap;
    private final boolean execute, remesh;

    SurfaceWrapping(Simulation sim, MeshPart source, Map<?,?> a) throws IOException {
        this.sim=sim; this.source=source;
        name=ExtendedActions.name(a);
        target=ExtendedActions.positive(a.get("target_m"));
        minimum=ExtendedActions.positive(a.get("min_m"));
        if (minimum>target) throw new IOException("最小表面尺寸超过了目标尺寸");
        if(a.containsKey("gap_closure_m") && (!(a.get("gap_closure_m") instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue()<0))
            throw new IOException("封缝尺寸须为非负的有限米数，0 表示关闭封缝。");
        gap=a.containsKey("gap_closure_m")?((Number)a.get("gap_closure_m")).doubleValue():0;
        if (!(a.get("execute") instanceof Boolean) || a.containsKey("remesh") && !(a.get("remesh") instanceof Boolean))
            throw new IOException("请明确是否执行包面，execute 与 remesh 使用布尔值");
        execute=(boolean)a.get("execute"); remesh=!Boolean.FALSE.equals(a.get("remesh"));
        var ops=sim.get(MeshOperationManager.class);
        ExtendedActions.unique(name,ops.getObjects());
        if(remesh)ExtendedActions.unique(name+" Remesh",ops.getObjects());
        ExtendedActions.unique(name+" Surface",sim.get(SimulationPartManager.class).getLeafParts());
    }
    static boolean setupOnly(String goal){
        var directives=CodexAssistant.goalDirectives(goal);
        String last=directives.isEmpty() ? goal : directives.get(directives.size()-1);
        if(last==null)return false;
        return last.matches("(?is).*(只建操作|仅建操作|只配置|仅配置|先不执行|暂不执行|不要执行包面|不运行包面|configure only|setup only|do not (?:run|execute) (?:the )?(?:surface )?wrap(?:per)?).*");
    }
    static boolean requestsRemesh(String goal){
        String latest=CodexAssistant.currentUserDirective(goal);
        return latest!=null && latest.matches("(?is).*(表面重划|表面重构网格|重划表面|surface re-?mesh|remesh (?:the )?surface).*")
            && !latest.matches("(?is).*(不(?:要|用|做|进行|执行|需要)?|禁止|暂缓|跳过|without|skip|do not).{0,6}(表面重划|重划表面|surface re-?mesh).*");
    }
    private static void absolute(PartsRelativeOrAbsoluteSize setting, double value, Units m) throws IOException {
        setting.getRelativeOrAbsoluteOption().setToAbsolute();
        setting.getAbsoluteSizeValue().setValueAndUnits(value,m);
        if(setting.getRelativeOrAbsoluteOption().getSelected()!=RelativeOrAbsoluteOption.ABSOLUTE ||
                Math.abs(setting.getAbsoluteSizeValue().getSIValue()-value)>1e-12*Math.max(1,value))
            throw new IOException("表面尺寸读回不一致");
    }
    private void sizes(AutoMeshOperation op, Units m) throws IOException {
        var values=op.getDefaultValues();
        values.get(BaseSize.class).setValueAndUnits(target,m);
        absolute(values.get(PartsTargetSurfaceSize.class),target,m);
        absolute(values.get(PartsMinimumSurfaceSize.class),minimum,m);
    }
    static SurfaceMesherPartDescriptionSource finishSource(Simulation sim, MeshPart part, AutoMeshOperation op) throws IOException {
        for(var d:sim.get(SimulationMeshPartDescriptionSourceManager.class).getObjects())
            if(d instanceof SurfaceMesherPartDescriptionSource s && op.equals(s.getOperation()) && s.getPartsDescribed().contains(part))return s;
        throw new IOException("未找到该表面重划操作在目标部件上的网格表示");
    }
    Map<String,Object> create(RotorAssembly.MeshRunner runner) throws IOException {
        var pm=sim.get(SimulationPartManager.class);var ops=sim.get(MeshOperationManager.class);
        var metres=(Units)sim.getUnitsManager().getObject("m");
        SurfaceWrapperAutoMeshOperation wrap=null; AutoMeshOperation finish=null; MeshOperationPart output=null;
        Map<String,Object> report=new LinkedHashMap<>();
        try {
            wrap=(SurfaceWrapperAutoMeshOperation)ops.createSurfaceWrapperAutoMeshOperation(List.of(source));
            wrap.setPresentationName(name);wrap.setMeshPartByPart(false);
            wrap.setDoCurvatureRefinement(true);wrap.setDoProximityRefinement(false);wrap.setDoGapClosure(gap>0);
            sim.getServer().getClientNotifyHandler().processCommandQueue(true);
            sizes(wrap,metres);
            var vals=wrap.getDefaultValues();
            var volume=vals.get(GlobalVolumeOfInterest.class).getVolumeOfInterestOption();
            volume.setSelected(GlobalVolumeOfInterestOption.Type.EXTERNAL);
            if(gap>0){
                var closure=vals.get(SurfaceWrapperGapClosure.class);
                closure.getGapClosureOption().setSelected(GapClosureOption.Type.SIZE);
                absolute(closure.getGapClosureSize(),gap,metres);
            }
            if(volume.getSelected()!=GlobalVolumeOfInterestOption.EXTERNAL || wrap.getDoGapClosure()!=(gap>0) || wrap.getMeshPartByPart())
                throw new IOException("外表面包面选项读回不一致");
            output=RotorAssembly.only(wrap.getOutputParts().getObjects(),MeshOperationPart.class,"独立包面输出");
            output.setPresentationName(name+" Surface");
            report.put("input_id",source.getObjectKeyAsString());report.put("output_id",output.getObjectKeyAsString());
            report.put("output_name",output.getPresentationName());report.put("wrapper_id",wrap.getObjectKeyAsString());
            report.put("target_m",target);report.put("min_m",minimum);report.put("gap_closure_m",gap);
            report.put("surface_executed",execute);report.put("surface_remesh",remesh);
            if(remesh){
                finish=ops.createAutoMeshOperation(List.of("star.resurfacer.ResurfacerAutoMesher"),List.of(output));
                finish.setPresentationName(name+" Remesh");
                var mesher=finish.getMeshers().hasMesher(ResurfacerAutoMesher.class);
                mesher.setDoProximityRefinement(false);mesher.setDoCurvatureRefinement(true);mesher.setMinimumFaceQuality(.2);
                sizes(finish,metres);report.put("surface_remesher_id",finish.getObjectKeyAsString());
            }
            if(execute)runStages(sim,source,wrap,output,finish,runner,report);
            return report;
        }catch(IOException|RuntimeException failure){
            // Remove only objects owned by this transaction, consumers before producers.
            try{
                if(finish!=null)ops.removeObjects(List.of(finish));
                var generated=wrap==null?List.<GeometryPart>of():List.copyOf(wrap.getOutputParts().getObjects());
                if(wrap!=null)ops.removeObjects(List.of(wrap));
                for(var p:generated)if(!p.equals(source)&&pm.getLeafParts().contains(p))pm.removeParts(List.of(p));
            }catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}
            throw failure;
        }
    }
    /** A resume references the actual independent wrapper chain; it never runs a volume mesher. */
    static final class Pending {
        final Simulation sim;
        final SurfaceWrapperAutoMeshOperation wrap;
        final MeshPart input;
        final MeshPart output;
        final AutoMeshOperation finish;
        Pending(Simulation sim, SurfaceWrapperAutoMeshOperation wrap, Map<?,?> request) throws IOException {
            this.sim=sim;
            this.wrap=wrap;
            if(wrap.getMeshPartByPart() || wrap.getDefaultValues().get(GlobalVolumeOfInterest.class)
                    .getVolumeOfInterestOption().getSelected()!=GlobalVolumeOfInterestOption.EXTERNAL)
                throw new IOException("请选择有独立输出的外表面包面操作");
            input=RotorAssembly.only(wrap.getInputGeometryObjects().getObjects(),MeshPart.class,"包面输入");
            output=RotorAssembly.only(wrap.getOutputParts().getObjects(),MeshOperationPart.class,"包面输出");
            var ops=sim.get(MeshOperationManager.class).getObjects();
            if(request.containsKey("remesh") && !(request.get("remesh") instanceof Boolean))
                throw new IOException("remesh 应为布尔值");
            if(Boolean.FALSE.equals(request.get("remesh"))){
                if(request.containsKey("finish_id"))throw new IOException("只包面与指定重划操作矛盾");
                finish=null;
            }else if(request.containsKey("finish_id")){
                var op=ops.stream().filter(candidate -> candidate.getObjectKeyAsString().equals(request.get("finish_id")))
                    .findFirst().orElseThrow(() -> new IOException("表面重划操作已不存在"));
                if(!(op instanceof AutoMeshOperation f)||!surfaceOnly(f))
                    throw new IOException("请选择仅重划该包面输出的纯表面操作");
                finish=f;
            }else{
                var candidates=ops.stream().filter(AutoMeshOperation.class::isInstance)
                    .map(AutoMeshOperation.class::cast).filter(this::surfaceOnly).toList();
                if(candidates.size()>1)throw new IOException("有多个可用的表面重划操作，请指定 finish_id");
                finish=candidates.isEmpty()?null:candidates.get(0);
                if(finish==null && Boolean.TRUE.equals(request.get("remesh")))throw new IOException("尚未配置该输出的纯表面重划操作");
            }
        }
        private boolean surfaceOnly(AutoMeshOperation f){
            return f.getMeshers().getObjects().size()==1 && f.getMeshers().hasMesher(ResurfacerAutoMesher.class)!=null
                && Set.copyOf(f.getInputGeometryObjects().getObjects()).equals(Set.of(output));
        }
        Map<String,Object> run(RotorAssembly.MeshRunner runner) throws IOException {
            Map<String,Object> r=new LinkedHashMap<>();
            r.put("input_id",input.getObjectKeyAsString());r.put("output_id",output.getObjectKeyAsString());
            r.put("output_name",output.getPresentationName());r.put("wrapper_id",wrap.getObjectKeyAsString());
            r.put("surface_executed",true);r.put("surface_remesh",finish!=null);
            if(finish!=null)r.put("surface_remesher_id",finish.getObjectKeyAsString());
            runStages(sim,input,wrap,output,finish,runner,r);
            return r;
        }
    }
    private static void runStages(Simulation sim,MeshPart source,SurfaceWrapperAutoMeshOperation wrap,MeshPart output,
            AutoMeshOperation finish,RotorAssembly.MeshRunner runner,Map<String,Object> report) throws IOException {
        var original=measure(source,null);
        report.put("input_surface",original);
        if(wrap.isDirty())runner.execute(wrap);
        if(!output.isClosed()||!output.isManifold())throw new IOException("包面输出没有通过闭合、流形检查");
        var last=measure(output,null);
        report.put("wrapped_surface",last);
        report.put("wrapped_closed",true);report.put("wrapped_manifold",true);
        if(finish!=null){
            if(finish.isDirty())runner.execute(finish);
            var description=finishSource(sim,output,finish);
            report.put("surface_description_id",description.getObjectKeyAsString());
            last=measure(output,description);
            report.put("remeshed_surface",last);
        }
        double sourceArea=((Number)original.get("area_m2")).doubleValue();
        if(sourceArea>0){
            double change=100*(((Number)last.get("area_m2")).doubleValue()/sourceArea-1);
            report.put("area_change_percent",change);
            boolean open=!source.isClosed();
            report.put("source_closed",!open);
            // A capped working copy retains the identity of the original, so adding a cap
            // cannot silently change the reference used in subsequent comparisons.
            var meta=source.getMetaData().getDataTable();
            double originalArea=sourceArea; boolean originalKnown=true;
            if(meta.containsKey(PlanarStlCap.ORIGINAL_ID)){
                String parent=String.valueOf(meta.get(PlanarStlCap.ORIGINAL_ID));
                originalKnown=false;
                var parts=sim.get(SimulationPartManager.class).getLeafParts();
                for(var part:parts)if(part instanceof MeshPart originalPart && parent.equals(part.getObjectKeyAsString())){
                    originalArea=((Number)measure(originalPart,null).get("area_m2")).doubleValue();
                    originalKnown=true;report.put("original_part_id",parent);
                    report.put("original_area_m2",originalArea);
                    break;
                }
            }
            double delta=100*(((Number)last.get("area_m2")).doubleValue()/originalArea-1);
            if(originalKnown)report.put("area_change_from_original_percent",delta);
            boolean review=Math.abs(change)>10 || Math.abs(delta)>10;
            report.put("shape_comparison",review?"review_area_change":"within_area_screen");
            if(review){
                String advice="表面积变化超过 10%，请核对薄壁双层、相交蒙皮和开口后再用于体网格。";
                if(open){
                    Path file=Files.createTempFile("gostar-open-rims-",".stl");
                    try{
                        source.exportStlPart(file.toString(),true);
                        var ends=PlanarStlCap.openings(file);
                        report.put("planar_end_openings",ends);
                        if(ends.size()==1 && Boolean.TRUE.equals(ends.get(0).get("verified_simple"))){
                            var e=ends.get(0);
                            advice+=" 找到一处平面自由边环，Lab "+e.get("axis")+"="+e.get("plane_m")+" m，共 "+e.get("boundary_edges")+" 条边。若该处应为实体端面，可在副本上只封此口并重新包面。";
                        }
                    }finally{Files.deleteIfExists(file);}
                }
                report.put("geometry_review",advice);
            }
        }
    }
    private static Map<String,Object> measure(MeshPart part, SurfaceMesherPartDescriptionSource representation) throws IOException {
        Path file=Files.createTempFile("gostar-facets-", ".stl");
        try{
            if(representation==null)part.exportStlPart(file.toString(),true);
            else representation.exportStlPartDescriptions(List.of(part),file.toString(),true);
            return triangleQuality(file);
        }finally{Files.deleteIfExists(file);}
    }
    // q = 4 sqrt(3) A / sum(edge^2), from 0 for a degenerate triangle to 1 for an equilateral one.
    static Map<String,Object> triangleQuality(Path path) throws IOException {
        try(InputStream in=new BufferedInputStream(Files.newInputStream(path),128*1024)){
            byte[] header=in.readNBytes(84);
            if(header.length!=84)throw new IOException("STL 三角面头部不完整");
            long n=Integer.toUnsignedLong(ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(80));
            if(n==0||Files.size(path)!=84+50*n)throw new IOException("表面表示为空或三角面长度不一致");
            byte[] record=new byte[50];ByteBuffer b=ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN);
            double minQ=1,area=0;long poor=0,degenerate=0;
            for(long i=0;i<n;i++){
                if(in.readNBytes(record,0,50)!=50)throw new IOException("三角面读回中断");
                b.position(12);
                double x=b.getFloat(),y=b.getFloat(),z=b.getFloat();
                double ux=b.getFloat()-x,uy=b.getFloat()-y,uz=b.getFloat()-z;
                double vx=b.getFloat()-x,vy=b.getFloat()-y,vz=b.getFloat()-z;
                double wx=ux-vx,wy=uy-vy,wz=uz-vz;
                double norm=Math.hypot(Math.hypot(uy*vz-uz*vy,uz*vx-ux*vz),ux*vy-uy*vx);
                double sum=ux*ux+uy*uy+uz*uz+vx*vx+vy*vy+vz*vz+wx*wx+wy*wy+wz*wz;
                double q=sum>0?2*Math.sqrt(3)*norm/sum:0;
                if(!Double.isFinite(q)||!Double.isFinite(norm))throw new IOException("表面读回包含非有限坐标");
                area+=norm*.5;minQ=Math.min(minQ,q);
                if(norm==0)degenerate++;
                if(q<.2)poor++;
            }
            return Map.of("triangles",n,"area_m2",area,"min_q",minQ,"below_q_0_2",poor,"below_q_0_2_percent",100.*poor/n,"degenerate",degenerate);
        }
    }
}
