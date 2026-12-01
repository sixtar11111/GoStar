package local.starccm.assistant;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import star.base.neo.DoubleVector;
import star.common.PartSurface;
import star.common.Region;
import star.common.Simulation;
import star.common.SimulationPartManager;
import star.common.Units;
import star.common.WallBoundary;
import star.meshing.*;
import star.resurfacer.VolumeControlResurfacerSizeOption;

/** Size a surface-only volume control from the measured hotspot and the actual wall sizing. */
final class SkewRefinement {
    final double target,halfExtent;
    final List<?> centre;
    private String label="GoStar skew refinement";
    private final double[] low=new double[3],high=new double[3];
    private SimpleBlockPart box;
    private VolumeCustomMeshControl control;
    private SkewRefinement(double h,List<?> xyz) {target=h/2;halfExtent=3*h;centre=xyz;
        for(int i=0;i<3;i++){
            double x=((Number)xyz.get(i)).doubleValue();low[i]=x-halfExtent;high[i]=x+halfExtent;
        }}
    static SkewRefinement plan(AutoMeshOperation op,Region region,Map<?,?> snapshot){
        var walls=new HashSet<PartSurface>();
        for(var b:region.getBoundaryManager().getBoundaries())if(b.getBoundaryType() instanceof WallBoundary)
            walls.addAll(b.getPartSurfaceGroup().getObjects());
        if(walls.isEmpty()||!(snapshot.get("skew_cells") instanceof Map<?,?> skew)
                || !(skew.get("regions") instanceof List<?> parts)||parts.size()!=1
                || !(parts.get(0) instanceof Map<?,?> spot)||!(spot.get("worst_lab_m") instanceof List<?> xyz))return null;
        double h=Double.NaN,min=Double.NaN,base=op.getDefaultValues().get(BaseSize.class).getInternalValue();
        for(var c:op.getCustomMeshControls().getObjects()){
            if(c.getPresentationName().startsWith("GoStar skew refinement"))return null;
            if(!(c instanceof SurfaceCustomMeshControl) || !c.getEnableControl())continue;
            var selection=c.getGeometryObjects().getObjects();
            if(java.util.Collections.disjoint(selection,walls))continue;
            if(c.getGeometryObjects().hasQuery()||!new HashSet<>(selection).equals(walls)||Double.isFinite(h)
                ||c.getCustomConditions().get(PartsTargetSurfaceSizeOption.class).getSelected()!=PartsTargetSurfaceSizeOption.CUSTOM
                ||c.getCustomConditions().get(PartsMinimumSurfaceSizeOption.class).getSelected()!=PartsMinimumSurfaceSizeOption.CUSTOM)return null;
            h=ExternalAeroWorkflow.activeSize(c.getCustomValues().get(PartsTargetSurfaceSize.class),base);
            min=ExternalAeroWorkflow.activeSize(c.getCustomValues().get(PartsMinimumSurfaceSize.class),base);
        }
        if(!Double.isFinite(h)||!Double.isFinite(min)||min<=0||h/2<min)return null;
        var lo=(List<?>)spot.get("min_lab_m");var hi=(List<?>)spot.get("max_lab_m");
        for(int i=0;i<3;i++)if(((Number)hi.get(i)).doubleValue()-((Number)lo.get(i)).doubleValue()>6*h)return null;
        return new SkewRefinement(h,xyz);
    }
    /** Repair only one compact, newly uncovered patch of an originally covered wall. */
    SkewRefinement uncovered(Map<?,?> before,Map<?,?> candidate){
        if(!MeshTrialQuality.comparable(candidate) || MeshTrialQuality.count(candidate,"at_least_90")!=0
               )return null;
        var old=MeshTrialQuality.wallCoverage(before);var now=MeshTrialQuality.wallCoverage(candidate);
        if(!old.keySet().equals(now.keySet()) || old.values().stream().anyMatch(v->v!=1.))return null;
        SkewRefinement patch=null;
        for(Object item:(List<?>)candidate.get("wall_prism_height_ranges")){
            var wall=(Map<?,?>)item;var c=(Map<?,?>)wall.get("first_prism_coverage");
            if(((Number)c.get("nonpositive_faces")).longValue()==0)continue;
            if(patch!=null || !(c.get("nonpositive_min_lab_m") instanceof List<?> lower)
                    || !(c.get("nonpositive_max_lab_m") instanceof List<?> upper))return null;
            patch=new SkewRefinement(2*target,centre);
            patch.label="GoStar first layer coverage";
            for(int k=0;k<3;k++){
                double a=((Number)lower.get(k)).doubleValue(), b=((Number)upper.get(k)).doubleValue();
                if(!Double.isFinite(a)||!Double.isFinite(b)||b<a||b-a>6*(2*target))return null;
                patch.low[k]=a-4*target;patch.high[k]=b+4*target;
            }
        }
        return patch;
    }
    Map<String,Object> bounds(){
        return Map.of("min_lab_m",List.of(low[0],low[1],low[2]),"max_lab_m",List.of(high[0],high[1],high[2]),"surface_target_m",target);
    }
    void apply(Simulation sim,AutoMeshOperation op)throws IOException{
        var metre=(Units)sim.getUnitsManager().getObject("m");
        box=sim.get(MeshPartFactory.class).createNewBlockPart(sim.get(SimulationPartManager.class));
        box.setPresentationName(label+" bounds");
        box.getCorner1().setCoordinate(metre,metre,metre,new DoubleVector(low));
        box.getCorner2().setCoordinate(metre,metre,metre,new DoubleVector(high));
        box.rebuildSimpleShapePart();
        control=op.getCustomMeshControls().createVolumeControl();control.setPresentationName(label);
        ExternalAeroWorkflow.select(sim,control,List.of(box));
        control.setEnableControl(true);
        var mode=control.getCustomConditions().get(VolumeControlResurfacerSizeOption.class);
        mode.setVolumeControlResurfacerSizeOption(true);
        var size=control.getCustomValues().get(VolumeControlSize.class);
        size.setAbsoluteSize(target,metre);
        sim.getServer().getClientNotifyHandler().processCommandQueue(true);
        if(!control.getEnableControl()||!mode.getVolumeControlResurfacerSizeOption()||Math.abs(size.getAbsoluteSizeValue().getInternalValue()-target)>target*1e-7)
            throw new IOException("局部表面加密控制读回不一致");
    }
    void undo(Simulation sim){
        if(control!=null)control.getManager().removeObjects(List.of(control));
        if(box!=null)sim.get(SimulationPartManager.class).removeParts(List.of(box));
    }
}
