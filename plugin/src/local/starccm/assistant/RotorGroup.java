package local.starccm.assistant;

import java.io.IOException;
import java.util.*;
import star.common.*;
import star.meshing.*;
import star.motion.*;

/** Plan every position against the same final layout before changing the first assembly. */
final class RotorGroup {
    private final List<Member> members=new ArrayList<>();
    private final List<MeshOperation> geometry=new ArrayList<>();
    private final double[] delta;

    private static final class Member {
        final RotorAssembly rotor;
        final List<Coordinate> coords;
        final List<List<Double>> original;
        final List<Double> origin;
        final List<List<Double>> momentOrigins;
        Member(RotorAssembly rotor){
            this.rotor=rotor;
            coords=rotor.translationCoordinates();
            original=coords.stream().map(c->List.copyOf(c.getSIValue())).toList();
            origin=List.copyOf(rotor.frame.getAxisOrigin().getSIVector());
            momentOrigins=rotor.moments.stream().map(m->List.copyOf(m.getOrigin().getSIVector())).toList();
        }
        void write(double[] d,Units units)throws IOException{
            for(int i=0;i<coords.size();i++)rotor.set(coords.get(i),RotorAssembly.add(original.get(i),d),units);
            rotor.frame.getAxisOrigin().setVectorAndUnits(RotorAssembly.add(origin,d),units);
            for(int i=0;i<rotor.moments.size();i++)
                rotor.moments.get(i).getOrigin().setVectorAndUnits(RotorAssembly.add(momentOrigins.get(i),d),units);
            rotor.sim.getServer().getClientNotifyHandler().processCommandQueue(true);
            for(int i=0;i<coords.size();i++)verify(coords.get(i).getSIValue(),original.get(i),d);
            verify(rotor.frame.getAxisOrigin().getSIVector(),origin,d);
            for(int i=0;i<rotor.moments.size();i++)verify(rotor.moments.get(i).getOrigin().getSIVector(),momentOrigins.get(i),d);
        }
        void verify(List<Double> actual,List<Double> start,double[] d)throws IOException{
            RotorAssembly.check(RotorAssembly.same(actual,RotorAssembly.add(start,d)),"布局坐标读回不一致："+rotor.rotor.getPresentationName());
        }
    }
    RotorGroup(Simulation sim,Region anchor,Map<?,?> plan)throws IOException{
        delta=SimulationActions.vector(plan.get("delta_m"));
        RotorAssembly.check(!plan.containsKey("target_origin_m"),"整组平移需要相对位移 delta_m");
        Map<SimpleCylinderPart,double[]> planned=new HashMap<>();
        for(var rotor:select(sim,anchor,plan)){
            members.add(new Member(rotor)); planned.put(rotor.cylinder,delta);
        }
        for(var member:members)member.rotor.checkParallelNeighborClearance(delta,planned);
        for(var member:members)geometry.add(member.rotor.transform);
        for(var member:members)geometry.add(member.rotor.geometry);
        geometry.add(RotorAssembly.producer(members.get(0).rotor.background));
    }
    static List<RotorAssembly> select(Simulation sim,Region anchor,Map<?,?> plan)throws IOException{
        boolean subset=plan.containsKey("region_ids");
        boolean connectedScope="all_connected".equals(plan.get("scope"));
        boolean all=connectedScope && !subset;
        RotorAssembly.check(all || subset && plan.get("region_ids") instanceof List<?> && (connectedScope || !plan.containsKey("scope") || "subset".equals(plan.get("scope")) || "region_ids".equals(plan.get("scope"))),"请选择同一布局全部旋转域或明确的 region_ids");

        var layout=new RotorAssembly(sim,anchor);
        Set<Region> connected=new LinkedHashSet<>();
        for(var item:sim.getInterfaceManager().getObjects())if(item instanceof BoundaryInterface link && link.getEnabled()){
            Region a=link.getRegion0(),b=link.getRegion1();
            Region other=layout.background.equals(a)?b:layout.background.equals(b)?a:null;
            if(other==null)continue;
            var motion=other.getValues().has(MotionSpecification.class);
            if(motion!=null && motion.getReferenceFrame() instanceof UserRotatingReferenceFrame)connected.add(other);
        }
        Set<String> requested=new LinkedHashSet<>();
        if(subset){
            for(Object id:(List<?>)plan.get("region_ids"))
                RotorAssembly.check(id instanceof String && requested.add((String)id),"旋转区域 ID 无效或重复");
            RotorAssembly.check(requested.contains(anchor.getObjectKeyAsString()),"区域选择必须包括动作目标");
        }
        List<RotorAssembly> selected=new ArrayList<>();
        Set<SimpleCylinderPart> cylinders=new HashSet<>();
        for(var region:connected){
            if(!all&&!requested.remove(region.getObjectKeyAsString()))continue;
            var rotor=region.equals(anchor)?layout:new RotorAssembly(sim,region);
            RotorAssembly.check(rotor.background.equals(layout.background),"所选桨不属于同一个布局");
            RotorAssembly.check(cylinders.add(rotor.cylinder),"所选桨共用旋转圆柱");
            selected.add(rotor);
        }
        RotorAssembly.check(!selected.isEmpty() && requested.isEmpty(),"所选旋转域不属于此布局");
        return selected;
    }
    List<String> regionIds(){
        return members.stream().map(m->m.rotor.rotor.getObjectKeyAsString()).sorted().toList();
    }
    String state(){
        var state=new TreeMap<String,Object>();
        for(var m:members)state.put(m.rotor.rotor.getObjectKeyAsString(),List.of(m.rotor.snapshot(),m.original,m.origin,m.momentOrigins));
        return ConfigurationEngine.stateToken(state);
    }
    Map<String,Object> apply(RotorAssembly.MeshRunner runner)throws IOException{
        var units=(Units)members.get(0).rotor.sim.getUnitsManager().getObject("m");
        Map<String,List<Double>> before=new LinkedHashMap<>(),after=new LinkedHashMap<>();
        List<Member> touched=new ArrayList<>();
        var previouslyClean=geometry.stream().filter(op->!op.isDirty()).toList();
        try{
            for(var m:members){
                touched.add(m);before.put(m.rotor.rotor.getPresentationName(),m.origin);
                m.write(delta,units);
            }
            for(var op:geometry)if(op.isDirty())runner.execute(op);
            for(var m:members)after.put(m.rotor.rotor.getPresentationName(),List.copyOf(m.rotor.frame.getAxisOrigin().getSIVector()));
        }catch(IOException|RuntimeException failure){
            Collections.reverse(touched);
            for(var m:touched)try{m.write(new double[3],units);}catch(Exception rollback){failure.addSuppressed(rollback);}
            for(var op:previouslyClean)try{if(op.isDirty())runner.execute(op);}catch(Exception rollback){failure.addSuppressed(rollback);}
            throw failure;
        }
        return Map.of("delta_m",List.of(delta[0],delta[1],delta[2]),"rotor_count",members.size(),
            "region_ids",regionIds(),"origins_before_m",before,"origins_after_m",after,"updated_geometry_ids",geometry.stream().map(MeshOperation::getObjectKeyAsString).toList());
    }
}
