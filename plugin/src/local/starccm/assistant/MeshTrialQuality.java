package local.starccm.assistant;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Compare like-for-like FV and wall measurements from the two meshes. */
final class MeshTrialQuality {
    private MeshTrialQuality() {}
    static double metric(Map<?,?> q,String name,String end) {
        if (q.get("quality_ranges") instanceof Map<?,?> ranges && ranges.get(name) instanceof Map<?,?> r
                && "available".equals(r.get("status")) && r.get(end) instanceof Number value) return value.doubleValue();
        return Double.NaN;
    }
    static long count(Map<?,?> q,String key) {
        if(q.get("skew_cells") instanceof Map<?,?> tail && tail.get(key) instanceof Number n)return n.longValue();
        return -1;
    }
    static Map<String,Object> values(Map<?,?> q) {
        Map<String,Object> values=new LinkedHashMap<>();
        values.put("cells",q.get("cell_count"));
        values.put("max_skew_deg",metric(q,"SkewnessAngle","max"));
        values.put("at_least_90",count(q,"at_least_90")); values.put("at_least_120",count(q,"at_least_120"));
        values.put("min_face_validity",metric(q,"FaceValidity","min")); values.put("min_cell_quality",metric(q,"CellQuality","min"));
        values.put("min_volume_m3",metric(q,"Volume","min"));
        values.put("min_volume_change",metric(q,"VolumeChange","min"));
        values.put("first_layer_wall_coverage",wallCoverage(q));
        if(!wallCoverage(q).isEmpty() && q.get("wall_prism_height_ranges") instanceof Collection<?> walls){
            long faces=0,positive=0;
            for(Object item:walls){
                Map<?,?> wall=(Map<?,?>)item;
                Map<?,?> coverage=(Map<?,?>)wall.get("first_prism_coverage");
                faces+=((Number)coverage.get("wall_faces")).longValue();
                positive+=((Number)coverage.get("positive_faces")).longValue();
            }
            values.put("wall_faces",faces);
            values.put("positive_first_layer_faces",positive);
        }
        values.values().removeIf(v->v instanceof Double n && !Double.isFinite(n));
        return values;
    }
    /** Both model context views use these saved measurements, including rejected attempts. */
    static void addPlanningEvidence(Map<String,Object> output,Map<?,?> actual){
        if(!(actual.get("quality_snapshot") instanceof Map<?,?> q))return;
        output.put("current_mesh_quality",values(q));
        if(!(q.get("quality_improvement") instanceof Map<?,?> repair))return;
        Map<String,Object> evidence=new LinkedHashMap<>();
        for(String key:List.of("status","reason","strategy","before","first_attempt","candidate","restored","attempts"))
            if(repair.containsKey(key))evidence.put(key,repair.get(key));
        if(repair.get("locations_before") instanceof Map<?,?> positions && positions.get("regions") instanceof List<?> regions
                && regions.size()==1 && regions.get(0) instanceof Map<?,?> region)
            for(String key:List.of("region","worst_lab_m"))if(region.containsKey(key))evidence.put(key,region.get(key));
        output.put("mesh_quality_comparison",evidence);
    }
    static Map<String,Double> wallCoverage(Map<?,?> q) {
        Map<String,Double> walls=new LinkedHashMap<>();
        if(!(q.get("wall_prism_height_ranges") instanceof Collection<?> list))return walls;
        for(Object raw:list) {
            if(!(raw instanceof Map<?,?> w) || !(w.get("first_prism_coverage") instanceof Map<?,?> c)
                    || !(c.get("wall_faces") instanceof Number n) || n.longValue()<=0
                    || !(c.get("positive_faces") instanceof Number positive))return Map.of();
            walls.put(String.valueOf(w.get("id")),positive.doubleValue()/n.doubleValue());
        }
        return walls;
    }
    static boolean comparable(Map<?,?> q){
        return q.get("read_errors") instanceof List<?> errors && errors.isEmpty()
            && q.get("mesh_geometry_issues") instanceof List<?> issues && issues.isEmpty()
            && q.get("cell_count") instanceof Number cells && cells.longValue()>0
            && metric(q,"Volume","min")>0 && metric(q,"CellQuality","min")>0 && metric(q,"FaceValidity","min")>0
            && Double.isFinite(metric(q,"SkewnessAngle","max")) && count(q,"at_least_90")>=0
            && count(q,"at_least_120")>=0 && !wallCoverage(q).isEmpty();
    }
    static boolean accept(Map<?,?> before,Map<?,?> after){
        return retains(before,after)
            && metric(after,"SkewnessAngle","max")<metric(before,"SkewnessAngle","max")-1;
    }
    static String rejection(Map<?,?> before, Map<?,?> after){
        if(!comparable(after))return "候选网格缺少有效的体网格或壁面测量";
        var reasons=new java.util.ArrayList<String>();
        var prior=wallCoverage(before);var now=wallCoverage(after);
        if(!prior.keySet().equals(now.keySet()))reasons.add("受检壁面集合发生变化");
        else if(prior.entrySet().stream().anyMatch(e->now.get(e.getKey())<e.getValue()-1e-10))
            reasons.add("壁面正首层高度覆盖率下降");
        if(metric(after,"FaceValidity","min")<metric(before,"FaceValidity","min")-1e-4)reasons.add("最小面有效性下降");
        if(metric(after,"CellQuality","min")<.95*metric(before,"CellQuality","min"))reasons.add("最小单元质量下降超过 5%");
        if(count(after,"at_least_90")>count(before,"at_least_90") || count(after,"at_least_120")>count(before,"at_least_120"))
            reasons.add("高偏斜单元数增加");
        if(metric(after,"SkewnessAngle","max")>=metric(before,"SkewnessAngle","max")-1)reasons.add("最大角改善不足 1°");
        return String.join("、",reasons);
    }
    static boolean retains(Map<?,?> before,Map<?,?> after){
        if(!comparable(before)||!comparable(after))return false;
        Map<String,Double> was=wallCoverage(before),now=wallCoverage(after);
        return was.keySet().equals(now.keySet()) && was.entrySet().stream().allMatch(e->now.get(e.getKey())>=e.getValue()-1e-10)
            && metric(after,"SkewnessAngle","max")<=metric(before,"SkewnessAngle","max")+1e-5
            && count(after,"at_least_90")<=count(before,"at_least_90")
            && count(after,"at_least_120")<=count(before,"at_least_120")
            && metric(after,"FaceValidity","min")>=metric(before,"FaceValidity","min")-1e-4
            && metric(after,"CellQuality","min")>=0.95*metric(before,"CellQuality","min");
    }
}
