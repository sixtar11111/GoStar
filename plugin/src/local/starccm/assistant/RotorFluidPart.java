package local.starccm.assistant;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import star.base.neo.DoubleVector;
import star.common.*;
import star.meshing.*;

/** Build one independently movable propeller and cylinder from a closed, oriented solid. */
final class RotorFluidPart {
    static final String ACTION="create_rotor_fluid_part";
    static final String HELP=ACTION+": id=closed blade/hub MeshPart, expected_state, reason, name=unique prefix, hub_in_part_m=measured original Lab shaft point, origin_m=requested Lab shaft point, axis=Lab unit shaft direction, radius_m=cylinder radius, axial_min_m and axial_max_m=signed axial offsets enclosing the blades. Creates a separate translation output, cylinder and rotor fluid subtraction. Use returned cylinder IDs as tools of a shared background subtraction, create separate fluid regions, couple each cylinder and configure each MRF. The input geometry keeps its original orientation.";
    final String name;
    final double[] hub,origin,axis;
    final double radius,min,max;
    final Simulation sim;
    final MeshPart blade;
    RotorFluidPart(Simulation s,MeshPart p,Map<?,?> a)throws IOException{
        sim=s;blade=p;name=ExtendedActions.name(a);
        hub=SimulationActions.vector(a.get("hub_in_part_m"));origin=SimulationActions.vector(a.get("origin_m"));axis=SimulationActions.vector(a.get("axis"));
        radius=ExtendedActions.positive(a.get("radius_m"));min=scalar(a.get("axial_min_m"));max=scalar(a.get("axial_max_m"));
        RotorAssembly.check(min<0 && max>0 && Math.abs(Math.hypot(Math.hypot(axis[0],axis[1]),axis[2])-1)<1e-8,"轴向偏移须跨过桨毂且轴向为单位向量");
        RotorAssembly.check(blade.isClosed()&&blade.isManifold(),"桨组件需为闭合流形表面");
        var names=Set.of(name+"_place",name+"_blade",name+"_cylinder",name+"_fluid");
        for(var part:s.get(SimulationPartManager.class).getLeafParts())RotorAssembly.check(!names.contains(part.getPresentationName()),"已有同名前缀的桨组件");
        for(var op:s.get(MeshOperationManager.class).getObjects())RotorAssembly.check(!names.contains(op.getPresentationName()),"已有同名前缀的网格操作");
    }
    private static double scalar(Object x)throws IOException{
        if(!(x instanceof Number n)||!Double.isFinite(n.doubleValue()))throw new IOException("轴向偏移需为有限数值");
        return n.doubleValue();
    }
    void checkClearance()throws IOException{
        var dir=Files.createTempDirectory("gostar-rotor-");var file=dir.resolve("blade.stl");
        try{
            blade.exportStlPart(file.toString(),true);
            long[] faces={0};
            GeometryBounds.triangles(file,vertices->{
                faces[0]++;
                for(double[] point:vertices){
                    double t=0;for(int i=0;i<3;i++)t+=(point[i]-hub[i])*axis[i];
                    double r=0;for(int i=0;i<3;i++)r=Math.hypot(r,point[i]-hub[i]-t*axis[i]);
                    RotorAssembly.check(t>min && t<max && r<radius,"指定圆柱不能完整包住桨叶，请核对单位、轴心、半径及轴向长度");
                }
            });
            RotorAssembly.check(faces[0]>0,"桨组件没有三角面");
        }finally{Files.deleteIfExists(file);Files.deleteIfExists(dir);}
    }
    private DoubleVector point(double axial){
        return new DoubleVector(new double[]{origin[0]+axial*axis[0],origin[1]+axial*axis[1],origin[2]+axial*axis[2]});
    }
    Map<String,Object> create()throws IOException{
        checkClearance();
        var pm=sim.get(SimulationPartManager.class);var ops=sim.get(MeshOperationManager.class);
        var metres=(Units)sim.getUnitsManager().getObject("m");var lab=sim.getCoordinateSystemManager().getLabCoordinateSystem();
        List<MeshOperation> createdOps=new ArrayList<>();
        SimpleCylinderPart cylinder=null;
        try{
            var transform=(TransformPartsOperation)ops.createTransformPartsOperation(List.of(blade));
            createdOps.add(transform);
            transform.setPresentationName(name+"_place");transform.setCreateNewOutputParts(true);
            var shift=transform.getTransforms().createTranslationControl();
            var vector=shift.getTranslationVector();vector.setCoordinateSystem(lab);
            vector.setCoordinate(metres,metres,metres,new DoubleVector(new double[]{origin[0]-hub[0],origin[1]-hub[1],origin[2]-hub[2]}));
            transform.execute();
            var positioned=RotorAssembly.only(transform.getOutputParts().getObjects(),MeshOperationPart.class,"新建的桨叶输出");
            positioned.setPresentationName(name+"_blade");
            var cyl=sim.get(MeshPartFactory.class).createNewCylinderPart(pm);cylinder=cyl;cyl.setPresentationName(name+"_cylinder");cyl.setCoordinateSystem(lab);
            cyl.getStartCoordinate().setCoordinate(metres,metres,metres,point(min));cyl.getEndCoordinate().setCoordinate(metres,metres,metres,point(max));
            cyl.getRadius().setValueAndUnits(radius,metres);cyl.rebuildSimpleShapePart();
            var sub=(SubtractPartsOperation)ops.createSubtractPartsOperation(List.of(cyl,positioned));createdOps.add(sub);sub.setTargetPart(cyl);
            sub.setPresentationName(name+"_fluid");sub.setPerformCADBoolean(false);sub.execute();
            var fluid=RotorAssembly.only(sub.getOutputParts().getObjects(),MeshOperationPart.class,"桨流体域");
            fluid.setPresentationName(name+"_fluid");
            RotorAssembly.check(!sub.isDirty() && fluid.isClosed() && fluid.isManifold(),"新建旋转流体部件未通过闭合检查");
            return Map.of("fluid_id",fluid.getObjectKeyAsString(),"cylinder_id",cyl.getObjectKeyAsString(),"positioned_blade_id",positioned.getObjectKeyAsString(),
                "origin_m",List.of(origin[0],origin[1],origin[2]),"radius_m",cyl.getRadius().getSIValue(),"surface_ids",ExtendedActions.ids(fluid.getPartSurfaces()));
        }catch(IOException|RuntimeException failure){
            Collections.reverse(createdOps);
            try{
                for(var op:createdOps){
                    List<GeometryPart> outputs=new ArrayList<>(op.getOutputParts().getObjects());
                    ops.removeObjects(List.of(op));
                    for(var output:outputs)if(!output.equals(blade) && pm.getLeafParts().contains(output))pm.removeParts(List.of(output));
                }
                if(cylinder!=null && pm.getLeafParts().contains(cylinder))pm.removeParts(List.of(cylinder));
            }catch(RuntimeException rollback){failure.addSuppressed(rollback);}
            throw failure;
        }
    }
}
