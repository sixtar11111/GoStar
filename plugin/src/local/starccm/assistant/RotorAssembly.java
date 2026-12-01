package local.starccm.assistant;

import java.io.IOException;
import java.util.*;
import star.base.neo.DoubleVector;
import star.common.*;
import star.flow.MomentReport;
import star.meshing.*;
import star.motion.*;
import star.surfacewrapper.SurfaceWrapperAutoMeshOperation;

/** Position an existing parametric rotor relative to Lab using the actual operation graph. */
final class RotorAssembly {
    static final String MOVE = "position_rotor_assembly";
    static final String GROUP = "translate_rotor_group";
    static final String MESH = "remesh_rotor_layout";
    static final String HELP = MOVE+": uses a rotating Region id, expected_state and exactly one Lab three-vector: target_origin_m (absolute point) or delta_m (displacement). Moves the existing blade translation, both cylinder ends, independent MRF origin and co-located shaft moment reports. Inspect rotor_assembly and preserve each original offset. "
        +"\n"+GROUP+": id=one rotating region in the layout, expected_state, delta_m=[dx,dy,dz] in Lab metres, plus scope=all_connected for the whole layout, or region_ids=[explicit rotating Region IDs including the anchor] for selected assemblies. An explicit nonempty region_ids list always filters the scope to exactly those regions. Translate the whole selection together. Check clearance at final positions, update blade, cylinder, MRF, shaft reports and regenerate geometry. Existing volume mesh requires remeshing separately. For a collective translation choose this action instead of serial moves."
        +"\n"+MESH+": uses a rotating Region id and expected_state. Rebuilds its connected rotor/background fluid mesh operations, initializes their interfaces and reads per-region cells and both coupled face counts; no solver steps.";
    final Simulation sim;
    final Region rotor;
    final Region background;
    final MeshOperation geometry;
    final SimpleCylinderPart cylinder;
    final TransformPartsOperation transform;
    final TranslationControl shift;
    final UserRotatingReferenceFrame frame;
    final BoundaryInterface link;
    final List<MomentReport> moments = new ArrayList<>();

    static void check(boolean ok, String message) throws IOException { if (!ok) throw new IOException(message); }
    static MeshOperation producer(Region r) throws IOException {
        var parts = List.copyOf(r.getPartGroup().getObjects());
        check(parts.size()==1 && parts.get(0) instanceof MeshOperationPart, "需要关联到单一可再生流体部件的区域");
        return ((MeshOperationPart)parts.get(0)).getOperation();
    }
    static <T> T only(Collection<?> items, Class<T> type, String description) throws IOException {
        var matches=items.stream().filter(type::isInstance).map(type::cast).toList();
        check(matches.size()==1,"无法唯一识别"+description);
        return matches.get(0);
    }
    static boolean depends(Region region, Object target, Set<MeshOperation> seen) {
        for(var p:region.getPartGroup().getObjects())if(depends(p,target,seen))return true;
        return false;
    }
    static boolean depends(Object p,Object target,Set<MeshOperation> seen) {
        if(p.equals(target))return true;
        if(!(p instanceof MeshOperationPart product))return false;
        var op=product.getOperation();
        if(op.equals(target))return true;
        if(!seen.add(op))return false;
        for(var input:op.getInputGeometryObjects().getObjects())if(depends(input,target,seen))return true;
        return false;
    }
    RotorAssembly(Simulation s, Region r) throws IOException {
        sim=s; rotor=r;
        var motion=r.getValues().has(MotionSpecification.class);
        check(motion!=null && motion.getReferenceFrame() instanceof UserRotatingReferenceFrame,"该区域没有独立的稳态旋转参考系");
        frame=(UserRotatingReferenceFrame)motion.getReferenceFrame();
        var lab=s.getCoordinateSystemManager().getLabCoordinateSystem();
        check(frame.getCoordinateSystem().equals(lab),"旋转参考系需要 Lab 坐标");
        geometry=producer(r);
        check(geometry instanceof SurfaceWrapperAutoMeshOperation || geometry instanceof SubtractPartsOperation,"旋转区几何需由封装或布尔减生成");
        var inputs=geometry.getInputGeometryObjects().getObjects();
        check(inputs.size()==2,"旋转区需能唯一配对圆柱与可移动桨组件");
        cylinder=only(inputs,SimpleCylinderPart.class,"旋转圆柱");
        var positioned=only(inputs,MeshOperationPart.class,"桨叶变换输出");
        check(positioned.getOperation() instanceof TransformPartsOperation,"桨组件需要可编辑的平移操作");
        transform=(TransformPartsOperation)positioned.getOperation();
        var controls=transform.getTransforms().getObjects();
        check(transform.getCreateNewOutputParts() && transform.getOutputParts().getObjects().size()==1,"桨叶需使用独立的单一平移输出");
        shift=only(controls,TranslationControl.class,"桨平移");
        for(var control:controls)if(control!=shift && !control.equals(shift)){
            check(control instanceof RotationControl && control.getIndex()>shift.getIndex() && control.getCoordinateSystem().equals(lab)
                && control.getEnableTransform(),"桨叶变换链包含无法联动的控制，请查看实际顺序和坐标系");
        }
        check(shift.getEnableTransform(),"桨叶平移控制已停用");
        check(cylinder.getCoordinateSystem().equals(lab) && shift.getTranslationVector().getCoordinateSystem().equals(lab),"桨与圆柱需使用 Lab 坐标");
        var links=new ArrayList<BoundaryInterface>();
        for(var i:s.getInterfaceManager().getObjects())if(i instanceof BoundaryInterface b && b.getEnabled() && (r.equals(b.getRegion0())||r.equals(b.getRegion1())))links.add(b);
        link=only(links,BoundaryInterface.class,"转静耦合界面");
        background=r.equals(link.getRegion0())?link.getRegion1():link.getRegion0();
        check(background!=null && producer(background) instanceof SubtractPartsOperation,"需要与该桨连通的静止域减运算");
        SubtractPartsOperation cavity=(SubtractPartsOperation)producer(background);
        check(cavity.getInputGeometryObjects().getObjects().contains(cylinder) && !cylinder.equals(cavity.getTargetPart()),"静止域孔与旋转域应引用同一圆柱");
        if(geometry instanceof SubtractPartsOperation sub)check(cylinder.equals(sub.getTargetPart()),"旋转域布尔目标需为圆柱");
        for(var other:s.getRegionManager().getRegions())if(!r.equals(other)){
            var spec=other.getValues().has(MotionSpecification.class);
            check(spec==null || !frame.equals(spec.getReferenceFrame()),"该参考系由多个区域共用");
            check(!depends(other,transform,new HashSet<>()) && (other.equals(background)||!depends(other,cylinder,new HashSet<>())),"其他流体部件共享该桨的平移或圆柱");
        }
        for(var rep:s.getReportManager().getObjects())if(rep instanceof MomentReport m && m.getCoordinateSystem().equals(lab)){
            var selection=m.getParts().getObjects();
            if(!selection.isEmpty() && selection.stream().allMatch(p->r.equals(p)||p instanceof Boundary b&&r.equals(b.getRegion()))
                && same(m.getOrigin().getSIVector(),frame.getAxisOrigin().getSIVector()))moments.add(m);
        }
    }
    static boolean same(List<Double> a,List<Double> b) {
        for(int i=0;i<3;i++)if(!Double.isFinite(a.get(i))||!Double.isFinite(b.get(i))||Math.abs(a.get(i)-b.get(i))>1e-9*Math.max(1,Math.abs(b.get(i))))return false;
        return true;
    }
    static DoubleVector add(List<Double> a, double[] d) {
        return new DoubleVector(new double[]{a.get(0)+d[0],a.get(1)+d[1],a.get(2)+d[2]});
    }
    Map<String,Object> snapshot(){
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("rotor",rotor.getPresentationName());m.put("background",background.getPresentationName());
        m.put("cylinder",cylinder.getPresentationName());m.put("transform",transform.getPresentationName());
        m.put("origin_m",List.copyOf(frame.getAxisOrigin().getSIVector()));m.put("translation_m",List.copyOf(shift.getTranslationVector().getSIValue()));
        m.put("start_m",List.copyOf(cylinder.getStartCoordinate().getSIValue()));m.put("end_m",List.copyOf(cylinder.getEndCoordinate().getSIValue()));
        m.put("radius_m",cylinder.getRadius().getSIValue());m.put("interface",link.getPresentationName());
        m.put("shaft_axis_lab",List.copyOf(frame.getAxisDirection().getSIVector()));
        m.put("blade_rotations",transform.getTransforms().getObjects().stream().filter(RotationControl.class::isInstance).map(RotationControl.class::cast).map(c->List.of(c.getIndex(),List.copyOf(c.getOrigin().getSIValue()),List.copyOf(c.getAxisVector().getSIValue()),c.getAngle().getSIValue())).toList());
        m.put("shaft_moments",moments.stream().map(MomentReport::getPresentationName).sorted().toList());return m;
    }
    List<Coordinate> translationCoordinates(){
        var coords=new ArrayList<>(List.of(shift.getTranslationVector(),cylinder.getStartCoordinate(),cylinder.getEndCoordinate()));
        for(var c:transform.getTransforms().getObjects())if(c instanceof RotationControl)coords.add(c.getOrigin());
        return coords;
    }
    double[] displacement(Map<?,?> action) throws IOException {
        check(action.containsKey("delta_m")!=action.containsKey("target_origin_m"),"给出一组绝对轴心 target_origin_m 或相对位移 delta_m");
        boolean absolute=action.containsKey("target_origin_m");
        double[] d=SimulationActions.vector(action.get(absolute?"target_origin_m":"delta_m"));
        for(int i=0;i<3;i++)if(absolute)d[i]-=frame.getAxisOrigin().getSIVector().get(i);
        checkParallelNeighborClearance(d,Map.of());
        return d;
    }
    // Exact finite-cylinder overlap for parallel shafts. Skew axes require the geometric rebuild.
    void checkParallelNeighborClearance(double[] delta,Map<SimpleCylinderPart,double[]> planned)throws IOException {
        var start=add(cylinder.getStartCoordinate().getSIValue(),delta);
        var end=add(cylinder.getEndCoordinate().getSIValue(),delta);
        var axis=new double[3];double length=0;
        for(int i=0;i<3;i++){axis[i]=end.get(i)-start.get(i);length=Math.hypot(length,axis[i]);}
        check(length>0 && Double.isFinite(length),"旋转圆柱轴长无效");
        for(int i=0;i<3;i++)axis[i]/=length;
        var cavity=producer(background);
        for(var input:cavity.getInputGeometryObjects().getObjects())if(input instanceof SimpleCylinderPart other && !other.equals(cylinder)
            && other.getCoordinateSystem().equals(cylinder.getCoordinateSystem())){
            double[] shift=planned.getOrDefault(other,new double[3]);
            var a=add(other.getStartCoordinate().getSIValue(),shift);var b=add(other.getEndCoordinate().getSIValue(),shift);
            double projA=0,projB=0;
            for(int i=0;i<3;i++){projA+=(a.get(i)-start.get(i))*axis[i];projB+=(b.get(i)-start.get(i))*axis[i];}
            double skew=0,dist=0;
            for(int i=0;i<3;i++){skew=Math.hypot(skew,b.get(i)-a.get(i)-(projB-projA)*axis[i]);dist=Math.hypot(dist,a.get(i)-start.get(i)-projA*axis[i]);}
            if(skew<=1e-9 && Math.max(projA,projB)>1e-9 && Math.min(projA,projB)<length-1e-9)
                check(dist+1e-9>=cylinder.getRadius().getSIValue()+other.getRadius().getSIValue(),"目标位置与另一旋转圆柱重叠："+other.getPresentationName());
        }
    }
    void set(Coordinate v, List<Double> value,Units m){v.setCoordinate(m,m,m,new DoubleVector(value.stream().mapToDouble(Double::doubleValue).toArray()));}
    void write(List<Coordinate> coords,List<List<Double>> xyz,List<Double> origin,double[] d,Units m){
        for(int i=0;i<coords.size();i++)set(coords.get(i),add(xyz.get(i),d),m);
        frame.getAxisOrigin().setVectorAndUnits(add(origin,d),m);
        for(var moment:moments)moment.getOrigin().setVectorAndUnits(add(origin,d),m);
        sim.getServer().getClientNotifyHandler().processCommandQueue(true);
    }
    Map<String,Object> move(Map<?,?> action)throws IOException {
        double[] d=displacement(action);
        var old=snapshot();
        var coords=translationCoordinates();
        var xyz=coords.stream().map(c->List.copyOf(c.getSIValue())).toList();
        var origin=List.copyOf(frame.getAxisOrigin().getSIVector());
        var metres=(Units)sim.getUnitsManager().getObject("m");
        if(d[0]==0 && d[1]==0 && d[2]==0)return Map.of("skipped",true,"validation","桨及旋转域已处于请求的轴心坐标 "+origin+" m。","after",old);
        try{
            write(coords,xyz,origin,d,metres);
            for(int i=0;i<coords.size();i++)check(same(coords.get(i).getSIValue(),add(xyz.get(i),d)),"桨或圆柱平移读回不一致");
            check(same(frame.getAxisOrigin().getSIVector(),add(origin,d)),"参考系轴心读回不一致");
            for(var moment:moments)check(same(moment.getOrigin().getSIVector(),add(origin,d)),"桨轴力矩原点读回不一致");
        }catch(IOException|RuntimeException failure){
            try{write(coords,xyz,origin,new double[3],metres);}catch(RuntimeException rollback){failure.addSuppressed(rollback);}
            throw failure;
        }
        return Map.of("before",old,"after",snapshot(),"delta_m",List.of(d[0],d[1],d[2]));
    }
    interface MeshRunner { void execute(MeshOperation operation)throws IOException; }
    Map<String,Object> mesh(MeshRunner runner)throws IOException {
        Set<Region> regions=new LinkedHashSet<>(List.of(background));
        List<star.common.Interface> links=new ArrayList<>();
        Map<Region,Boundary> interfaceWalls=new LinkedHashMap<>();
        for(var i:sim.getInterfaceManager().getObjects())if(i instanceof BoundaryInterface b && b.getEnabled()
            && (background.equals(b.getRegion0())||background.equals(b.getRegion1()))){
            boolean bgFirst=background.equals(b.getRegion0());
            Region neighbor=bgFirst?b.getRegion1():b.getRegion0();
            var motion=neighbor==null?null:neighbor.getValues().has(MotionSpecification.class);
            if(motion==null || !(motion.getReferenceFrame() instanceof UserRotatingReferenceFrame))continue;
            regions.add(neighbor);links.add(b);
            check(interfaceWalls.put(neighbor,bgFirst?b.getParentBoundary1():b.getParentBoundary0())==null,"一个桨区关联了多个转静界面，需要核对分区");

        }
        List<MeshOperation> geometryOps=new ArrayList<>();
        Set<GeometryPart> volumes=new LinkedHashSet<>();
        for(var r:regions){
            check(r!=null,"转静接口缺少区域");
            var op=producer(r);geometryOps.add(op);
            volumes.add((GeometryPart)r.getPartGroup().getObjects().iterator().next());
        }
        Set<GeometryPart> covered=new HashSet<>();List<AutoMeshOperation> meshers=new ArrayList<>();
        for(var op:sim.get(MeshOperationManager.class).getObjects())if(op instanceof AutoMeshOperation mesh && !(op instanceof SurfaceWrapperAutoMeshOperation)){
            var parts=mesh.getInputGeometryObjects().getObjects();
            if(Collections.disjoint(parts,volumes))continue;
            check(volumes.containsAll(parts),"体网格操作还选中了此布局以外的部件");
            for(var p:parts)check(covered.add((GeometryPart)p),"多个体网格操作覆盖同一流体部件");
            meshers.add(mesh);
        }
        check(covered.equals(volumes),"布局中有流体区域缺少体网格操作");
        for(var op:geometryOps)if(op.isDirty())runner.execute(op);
        for(var mesh:meshers)runner.execute(mesh);
        sim.getInterfaceManager().initializeInterfaces(links);
        sim.getServer().getClientNotifyHandler().processCommandQueue(true);
        var rep=sim.getRepresentationManager().getObject("Volume Mesh");
        check(rep instanceof FvRepresentation,"缺少 Volume Mesh");
        var fv=(FvRepresentation)rep;
        Map<String,Long> cells=new LinkedHashMap<>();Map<String,List<Long>> faces=new LinkedHashMap<>();
        Map<String,Long> rotorWalls=new LinkedHashMap<>();Map<String,List<Long>> uncovered=new LinkedHashMap<>();
        for(var r:regions){
            var fr=fv.getFvRegionManager().getFvRegion(r);
            check(fr!=null && fr.getCellCount()>0,"区域未生成体网格："+r);
            cells.put(r.getPresentationName(),fr.getCellCount());
            if(interfaceWalls.containsKey(r)){
                long wallFaces=0;
                for(var fb:fr.getFvBoundaries().getObjects()){
                    var b=fb.getBoundary();
                    if(b.getBoundaryType() instanceof WallBoundary && !b.equals(interfaceWalls.get(r))
                        && !b.isInternallyManaged() && !b.getPartSurfaceGroup().getObjects().isEmpty())wallFaces+=fb.getFaceCount();
                }
                check(wallFaces>0,"旋转流体区缺少实际桨叶壁面："+r);
                rotorWalls.put(r.getPresentationName(),wallFaces);
            }
        }
        for(var item:links){
            var b=(BoundaryInterface)item;
            var counts=new ArrayList<Long>();
            for(var side:List.of(b.getBoundary0(),b.getBoundary1())){
                var fr=fv.getFvRegionManager().getFvRegion(side.getRegion());
                var fb=fr.getFvBoundaries().getFvBoundary(side);
                check(fb!=null && fb.getFaceCount()>0,"转静界面缺少耦合面："+b);counts.add((long)fb.getFaceCount());
            }
            faces.put(b.getPresentationName(),counts);
            var residual=new ArrayList<Long>();
            for(var parent:List.of(b.getParentBoundary0(),b.getParentBoundary1())){
                var fb=fv.getFvRegionManager().getFvRegion(parent.getRegion()).getFvBoundaries().getFvBoundary(parent);
                check(fb!=null,"无法读取界面母边界："+parent);residual.add((long)fb.getFaceCount());
            }
            uncovered.put(b.getPresentationName(),residual);
        }
        return Map.of("region_cells",cells,"interface_faces",faces,"uncoupled_parent_faces",uncovered,"rotor_wall_faces",rotorWalls,"mesh_operations",meshers.stream().map(MeshOperation::getPresentationName).toList());
    }
}
