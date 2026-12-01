package local.starccm.assistant;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Answers requests to confirm routine sizing from the current native measurement. */
final class RoutineEngineeringDefaults {
    private RoutineEngineeringDefaults() {}
    private static final Pattern DOMAIN=Pattern.compile("(?iu)域范围|域尺寸|域大小|域边界|外域|远场(?:距离|净距|范围|尺寸)|外流场|流体域|计算域|domain (?:bounds|extent|size|range)|far.?field (?:extent|clearance|distance)");
    private static final Pattern MESH=Pattern.compile("(?iu)网格(?:基准|基本|目标|最小|最大|表面|基础|尺寸)|(?:基准|基础|最小|表面|目标)网格|表面(?:最小|目标)尺寸|base size|(?:surface|mesh) (?:size|sizing|resolution)");
    private static final Pattern PRISM=Pattern.compile("(?iu)棱柱(?:层|参数)|首层(?:高度|厚度)|边界层网格|prism (?:layers?|thickness)|first.layer (?:height|thickness)");
    private static final Pattern ASK=Pattern.compile("(?iu)采用|使用|套用|接受|确认|同意|是否按|可以按|合适吗|可以吗|推荐|建议|use|accept|apply|confirm|recommend|proceed");
    private static final Pattern PHYSICAL_CHOICES=Pattern.compile("(?iu)请(?:选择|指定|提供|给出|告诉)|还是|哪个|哪一个|选哪|哪一侧|来流方向|旋向|旋转轴|参考面积|迎角|攻角|湍流模型|边界(?:类型|条件)|删除|覆盖|清除|which| or |delete|overwrite|rotation axis|direction of flow|reference area|angle of attack|boundary condition|turbulence model");

    static String answer(String question,String goal,Map<?,?> facts){
        if(question==null||goal==null||facts==null||!ASK.matcher(question).find())return "";
        if(goal.matches("(?is).*(?:等我确认|先让我确认|先征求|先问我|先给.{0,5}方案|确认后再|ask me first|wait for (?:my )?confirmation).*"))return "";
        if(!goal.matches("(?is).*(?:划分|划网格|绘制|创建|建立|生成|设置|调整|修改|配置|计算|仿真|模拟|模拟器|求解|网格化|meshing|mesh|simulate|set.?up|simulation|solve|configure|generate|build|create).*"))return "";
        // An optional invitation to provide alternative dimensions does not invalidate the measured default.
        String confirmation=question.replaceFirst("(?isu)(?<=[?？])\\s*(?:(?:如|若)(?:须|需|想|要)(?:更改|修改|调整)|if you (?:wish|want) to change)[^?？]*$","");
        if(PHYSICAL_CHOICES.matcher(confirmation).find())return "";
        if(!(facts.get("measurements") instanceof Map<?,?> measure)
            ||!(measure.get("body_id") instanceof String id)||id.isBlank()||!bounds(measure.get("bounds")))return "";
        boolean domain=DOMAIN.matcher(question).find(), mesh=MESH.matcher(question).find(), prism=PRISM.matcher(question).find();
        if(!domain&&!mesh&&!prism)return "";
        StringBuilder guidance=new StringBuilder("按当前仿真的实测建议继续，用户指定的数值优先。");
        if(domain){
            if(facts.containsKey("domain_warning")||!bounds(facts.get("suggested_domain_bounds_m"))
                ||!positive(facts.get("domain_reference_length_m"))||!(facts.get("domain_clearance_m") instanceof Map<?,?> clearance)
                ||!positive(clearance.get("upstream"))||!positive(clearance.get("downstream"))||!positive(clearance.get("free_side")))return "";
            guidance.append("采用 suggested_domain_bounds_m，未指定的上游、下游和自由侧净距分别取 ")
                    .append(clearance.get("upstream")).append("、").append(clearance.get("downstream")).append("、").append(clearance.get("free_side")).append(" m。");
        }
        if(mesh){
            if(!(facts.get("mesh") instanceof Map<?,?> sizing)||!positive(sizing.get("base_size_m"))
                ||!positive(sizing.get("wing_target_m"))||!positive(sizing.get("wing_min_m")))return "";
            guidance.append("沿用原生 mesh 建议中适合所选表面的基准、目标和最小尺寸。");
        }
        if(prism){
            if(!(facts.get("near_wall") instanceof Map<?,?> wall)||!positive(wall.get("first_layer_full_thickness_m"))
                ||!positive(wall.get("layers"))||!positive(wall.get("total_thickness_m"))
                ||String.valueOf(wall.get("core_transition_check")).contains("review required"))return "";
            guidance.append("使用已按本工况计算的 near_wall 首层厚度、层数及总厚度。");
        }
        return guidance.toString();
    }

    private static boolean positive(Object o){return o instanceof Number n&&Double.isFinite(n.doubleValue())&&n.doubleValue()>0;}
    private static boolean bounds(Object input){
        if(!(input instanceof Map<?,?> b)||!(b.get("min_m") instanceof List<?> lo)||!(b.get("max_m") instanceof List<?> hi)||lo.size()!=3||hi.size()!=3)return false;
        for(int i=0;i<3;i++)if(!(lo.get(i) instanceof Number a)||!(hi.get(i) instanceof Number z)
                ||!Double.isFinite(a.doubleValue())||!Double.isFinite(z.doubleValue())||a.doubleValue()>=z.doubleValue())return false;
        return true;
    }
}
