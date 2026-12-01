package local.starccm.assistant;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import star.base.neo.DoubleVector;
import star.common.*;
import star.motion.*;

/** A steady moving reference frame on one explicit fluid region, expressed in Lab. */
final class RotatingRegion {
    static final String ACTION = "configure_rotating_frame";
    static final String HELP = "configure_rotating_frame: id=旋转流体Region真实ID, expected_state, reason, rpm=带符号转速, axis=Lab单位方向三分量, origin_m=Lab轴心三分量(米)。先配置稳态流体连续体。写入并读回参考系；新参数使用独立参考系，现有其他区不受影响。保持壁面已有相对运动及界面设置，按需分别核对。";
    private RotatingRegion() {}

    private static boolean hasFlow(PhysicsContinuum physics) {
        return physics!=null && (physics.getEnabledModels().containsKey("star.segregatedflow.SegregatedFlowModel") ||
            physics.getEnabledModels().containsKey("star.coupledflow.CoupledFlowModel"));
    }

    static Map<String,Object> snapshot(Region region) {
        if (!hasFlow(region.getPhysicsContinuum())) return Map.of();
        MotionSpecification spec = region.getValues().has(MotionSpecification.class);
        if (spec == null || spec.getReferenceFrame() == null) return Map.of();
        ReferenceFrameBase frame = spec.getReferenceFrame();
        if (!(frame instanceof UserRotatingReferenceFrame))
            return Map.of("name", frame.getPresentationName(), "lab", frame.isLabReferenceFrame());
        UserRotatingReferenceFrame rotating = (UserRotatingReferenceFrame) frame;
        return Map.of("name", frame.getPresentationName(), "id", frame.getObjectKeyAsString(),
            "coordinates", rotating.getCoordinateSystem().getPresentationName(),
            "rpm", rotating.getRotationRate().getSIValue() * 60 / (2 * Math.PI),
            "origin_m", List.copyOf(rotating.getAxisOrigin().getSIVector()),
            "axis", List.copyOf(rotating.getAxisDirection().getSIVector()));
    }

    static void validate(Region region, Map<?,?> action) throws IOException {
        double[] axis = SimulationActions.vector(action.get("axis"));
        double length = Math.hypot(Math.hypot(axis[0],axis[1]),axis[2]);
        if (Math.abs(length-1)>1e-6) throw new IOException("axis 需要 Lab 单位方向向量");
        SimulationActions.vector(action.get("origin_m"));
        if (!(action.get("rpm") instanceof Number) || !Double.isFinite(((Number)action.get("rpm")).doubleValue()))
            throw new IOException("rpm 需要带符号的有限数值");
        PhysicsContinuum physics = region.getPhysicsContinuum();
        if (!hasFlow(physics) || !physics.getEnabledModels().containsKey(SteadyModel.class.getName()))
            throw new IOException("需要已有三维稳态流动物理模型");
        MotionSpecification spec = region.getValues().has(MotionSpecification.class);
        if (spec == null ||
            !(spec.getMotion() instanceof StationaryMotion))
            throw new IOException("需已有稳态流体区域和静止网格；请先核对连续体与运动模式");
    }

    private static boolean same(List<?> measured, double[] requested) {
        if (measured.size()!=requested.length) return false;
        for (int i=0;i<requested.length;i++)
            if (!close(((Number)measured.get(i)).doubleValue(), requested[i])) return false;
        return true;
    }
    private static boolean close(double a,double b) {
        return Double.isFinite(a) && Math.abs(a-b)<=1e-9*Math.max(1,Math.abs(b));
    }
    private static boolean matches(UserRotatingReferenceFrame frame, CoordinateSystem lab, double rpm, double[] axis, double[] origin) {
        return frame.getCoordinateSystem().equals(lab) && close(frame.getRotationRate().getSIValue()*60/(2*Math.PI),rpm)
            && same(frame.getAxisDirection().getSIVector(),axis) && same(frame.getAxisOrigin().getSIVector(),origin);
    }

    static Map<String,Object> apply(Simulation sim, Region region, Map<?,?> action) throws IOException {
        validate(region,action);
        MotionSpecification spec = region.getValues().get(MotionSpecification.class);
        ReferenceFrameBase old=spec.getReferenceFrame();
        CoordinateSystem lab=sim.getCoordinateSystemManager().getLabCoordinateSystem();
        double rpm=((Number)action.get("rpm")).doubleValue();
        double[] axis=SimulationActions.vector(action.get("axis")), origin=SimulationActions.vector(action.get("origin_m"));
        if(old instanceof UserRotatingReferenceFrame && matches((UserRotatingReferenceFrame)old,lab,rpm,axis,origin))
            return snapshot(region);
        ReferenceFrameManager manager=sim.get(ReferenceFrameManager.class);
        UserRotatingReferenceFrame frame=manager.createReferenceFrame(UserRotatingReferenceFrame.class,"GoStar MRF "+region.getPresentationName());
        try {
            frame.setCoordinateSystem(lab);
            frame.getAxisDirection().setVector(new DoubleVector(axis));
            frame.getAxisOrigin().setVectorAndUnits(new DoubleVector(origin),(Units)sim.getUnitsManager().getObject("m"));
            frame.getRotationRate().setValueAndUnits(rpm,(Units)sim.getUnitsManager().getObject("rpm"));
            if(!spec.isReferenceFrameCompatible(frame))throw new IOException("所选区域与旋转参考系不兼容");
            spec.setReferenceFrame(frame);
            sim.getServer().getClientNotifyHandler().processCommandQueue(true);
            if (!spec.getReferenceFrame().equals(frame) || !matches(frame,lab,rpm,axis,origin))throw new IOException("旋转参考系的实际状态与请求不同");
            return snapshot(region);
        } catch (IOException|RuntimeException failure) {
            try {
                if(spec.getReferenceFrame().equals(frame))spec.setReferenceFrame(old);
                manager.removeObjects(frame);
            } catch(RuntimeException rollback){failure.addSuppressed(rollback);}
            throw failure;
        }
    }
}
