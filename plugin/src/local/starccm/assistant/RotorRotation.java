package local.starccm.assistant;

import java.io.IOException;
import java.util.*;
import star.base.neo.DoubleVector;
import star.common.*;
import star.meshing.*;

/** Rotate the regenerable blade output, the cylinder and the shaft frame in Lab. */
final class RotorRotation {
    static final String ACTION="rotate_rotor_group";
    static final String HELP=ACTION+": id=one live rotating Region, expected_state, scope=" + "\"all_connected\" for the whole layout (one action for all hubs). For a subset use scope=\"subset\" and region_ids=[selected IDs including anchor], axis_lab=[x,y,z], angle_deg=signed right-hand degrees, pivot=each_hub or pivot=lab_point with point_m=[x,y,z]. Updates blade RotationControl, cylinder endpoints, MRF and shaft moment axes. For requested volume mesh use remesh_rotor_layout afterwards. Never implement layout rotation as a standalone frame setter.";
    private final List<Entry> entries=new ArrayList<>();
    private final List<MeshOperation> geometry=new ArrayList<>();
    private final double[] axis;
    private final double angle;
    private final String pivot;
    private final Units metres, degrees;

    private static final class Entry {
        final RotorAssembly rotor;
        final List<Double> centre, origin, start, end, shaft;
        final Map<VectorPhysicalQuantity,List<Double>> directions=new LinkedHashMap<>(), origins=new LinkedHashMap<>();
        RotationControl control;
        Entry(RotorAssembly rotor,List<Double> common){
            this.rotor=rotor;
            origin=List.copyOf(rotor.frame.getAxisOrigin().getSIVector());
            centre=common==null?origin:common;
            start=List.copyOf(rotor.cylinder.getStartCoordinate().getSIValue()); end=List.copyOf(rotor.cylinder.getEndCoordinate().getSIValue());
            shaft=List.copyOf(rotor.frame.getAxisDirection().getSIVector());
            directions.put(rotor.frame.getAxisDirection(),shaft); origins.put(rotor.frame.getAxisOrigin(),origin);
            for(var report:rotor.moments){
                origins.put(report.getOrigin(),List.copyOf(report.getOrigin().getSIVector()));
                var dir=List.copyOf(report.getDirection().getSIVector());
                // Fixed-component moment reports keep their Lab direction; shaft moments follow the shaft.
                double norm=0, dot=0, shaftNorm=0;
                for(int i=0;i<3;i++){norm+=dir.get(i)*dir.get(i);shaftNorm+=shaft.get(i)*shaft.get(i);dot+=dir.get(i)*shaft.get(i);}
                if(norm>0 && shaftNorm>0 && Math.abs(dot)/Math.sqrt(norm*shaftNorm)>1-1e-9)directions.put(report.getDirection(),dir);
            }
        }
    }
    RotorRotation(Simulation sim,Region anchor,Map<?,?> plan)throws IOException{
        axis=CommonActions060.unitVector(plan.get("axis_lab"),"axis_lab");
        RotorAssembly.check(plan.get("angle_deg") instanceof Number,"请给出带符号的 angle_deg");
        angle=((Number)plan.get("angle_deg")).doubleValue();
        RotorAssembly.check(Double.isFinite(angle)&&angle!=0,"旋转角度须为非零有限值，单位为度");
        pivot=String.valueOf(plan.get("pivot"));
        RotorAssembly.check((pivot.equals("each_hub")&&!plan.containsKey("point_m"))||(pivot.equals("lab_point")&&plan.containsKey("point_m")),"请明确绕各自轴心或给出公共轴上的 Lab 点");
        List<Double> common=pivot.equals("lab_point")?vec(SimulationActions.vector(plan.get("point_m"))):null;
        metres=(Units)sim.getUnitsManager().getObject("m");degrees=(Units)sim.getUnitsManager().getObject("deg");
        for(var rotor:RotorGroup.select(sim,anchor,plan))entries.add(new Entry(rotor,common));
        for(var e:entries)geometry.add(e.rotor.transform);
        for(var e:entries)geometry.add(e.rotor.geometry);
        geometry.add(RotorAssembly.producer(entries.get(0).rotor.background));
    }
    private static List<Double> vec(double[] a){return List.of(a[0],a[1],a[2]);}
    private DoubleVector rotated(List<Double> p,List<Double> centre){
        double[] v=new double[3];double dot=0, c=Math.cos(Math.toRadians(angle)),s=Math.sin(Math.toRadians(angle));
        for(int i=0;i<3;i++){v[i]=p.get(i)-(centre==null?0:centre.get(i));dot+=axis[i]*v[i];}
        double[] t=new double[3];
        for(int i=0;i<3;i++){int j=(i+1)%3,k=(i+2)%3;t[i]=(centre==null?0:centre.get(i))+c*v[i]+s*(axis[j]*v[k]-axis[k]*v[j])+(1-c)*dot*axis[i];}
        return new DoubleVector(t);
    }
    List<String> ids(){return entries.stream().map(e->e.rotor.rotor.getObjectKeyAsString()).sorted().toList();}
    String state(){
        var live=new TreeMap<String,Object>();
        for(var e:entries){
            var reports=new TreeMap<String,Object>();
            for(var m:e.rotor.moments)reports.put(m.getObjectKeyAsString(),List.of(List.copyOf(m.getOrigin().getSIVector()),List.copyOf(m.getDirection().getSIVector())));
            live.put(e.rotor.rotor.getObjectKeyAsString(),List.of(e.rotor.snapshot(),reports));
        }
        return ConfigurationEngine.stateToken(live);
    }
    private void coordinates(Entry e,boolean restore){
        var r=e.rotor;
        r.set(r.cylinder.getStartCoordinate(),restore?e.start:rotated(e.start,e.centre),metres);
        r.set(r.cylinder.getEndCoordinate(),restore?e.end:rotated(e.end,e.centre),metres);
        for(var v:e.origins.entrySet())v.getKey().setVectorAndUnits(restore?new DoubleVector(v.getValue()):rotated(v.getValue(),e.centre),metres);
        for(var v:e.directions.entrySet())v.getKey().setVector(restore?new DoubleVector(v.getValue()):rotated(v.getValue(),null));
    }
    private void checkSame(List<Double> a,List<Double> b,String name)throws IOException{RotorAssembly.check(RotorAssembly.same(a,b),"旋转读回不一致："+name);}
    Map<String,Object> apply(RotorAssembly.MeshRunner runner)throws IOException{
        List<Entry> touched=new ArrayList<>();var clean=geometry.stream().filter(op->!op.isDirty()).toList();
        Map<String,Object> finalShafts=new LinkedHashMap<>();
        try{
            for(var e:entries){
                var r=e.rotor;touched.add(e);
                int previous=r.transform.getTransforms().getObjects().stream().mapToInt(TransformControl::getIndex).max().orElseThrow();
                e.control=r.transform.getTransforms().createRotationControl();
                e.control.setCoordinateSystem(r.sim.getCoordinateSystemManager().getLabCoordinateSystem());
                RotorAssembly.check(e.control.getIndex()>previous,"新旋转控制未排在已有桨叶变换之后");
                r.set(e.control.getOrigin(),e.centre,metres);
                Coordinate direction=e.control.getAxisVector();
                direction.setCoordinate(direction.getUnits0(),direction.getUnits1(),direction.getUnits2(),new DoubleVector(axis));
                e.control.getAngle().setValueAndUnits(angle,degrees);
                coordinates(e,false);
                r.sim.getServer().getClientNotifyHandler().processCommandQueue(true);
                checkSame(e.control.getOrigin().getSIValue(),e.centre,"桨叶支点");
                checkSame(direction.getSIValue(),vec(axis),"旋转轴");
                RotorAssembly.check(Math.abs(e.control.getAngle().getSIValue()-Math.toRadians(angle))<1e-9,"桨叶角度读回不一致");
                checkSame(r.cylinder.getStartCoordinate().getSIValue(),rotated(e.start,e.centre),"圆柱起点");
                checkSame(r.cylinder.getEndCoordinate().getSIValue(),rotated(e.end,e.centre),"圆柱终点");
                for(var v:e.directions.entrySet())checkSame(v.getKey().getSIVector(),rotated(v.getValue(),null),"轴方向");
                for(var v:e.origins.entrySet())checkSame(v.getKey().getSIVector(),rotated(v.getValue(),e.centre),"轴心");
                finalShafts.put(r.rotor.getPresentationName(),List.copyOf(r.frame.getAxisDirection().getSIVector()));
            }
            for(var e:entries)e.rotor.checkParallelNeighborClearance(new double[3],Map.of());
            for(var op:geometry)if(op.isDirty())runner.execute(op);
        }catch(IOException|RuntimeException failure){
            Collections.reverse(touched);
            for(var e:touched)try{
                if(e.control!=null)e.rotor.transform.getTransforms().remove(e.control);
                coordinates(e,true);
            }catch(RuntimeException rollback){failure.addSuppressed(rollback);}
            for(var op:clean)try{if(op.isDirty())runner.execute(op);}catch(Exception rollback){failure.addSuppressed(rollback);}
            throw failure;
        }
        return Map.of("region_ids",ids(),"shaft_axes_after",finalShafts,"pivot",pivot,"axis_lab",vec(axis),"angle_deg",angle,"rotor_count",entries.size());
    }
}
