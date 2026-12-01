package local.starccm.assistant;

import java.util.List;
import java.util.Map;

/** Finish an already authorized run after an idle model response.
 * Any extra clause that cannot be checked stays with the selected model. */
final class SolverContinuation {
    private SolverContinuation() {}
    static boolean goalCovered(String goal, Map<?,?> saved) {
        String n=RecommendationContext.NUM, optional="\\s*(?:为|是|=|:|：)?\\s*";
        for(String directive:CodexAssistant.goalDirectives(goal)){
            for(String raw:directive.strip().split("[,，。;；!！\\n]+")){
                String c=raw.strip();
                if(c.isEmpty() || c.matches("(?:好|好的|确认|同意|继续|执行|开始|授权)(?:执行)?"))continue;
                String run=c.replaceFirst("^(请你|请)?(?:在|从)(?:已有|现有|当前)(?:的)?(?:体?网格(?:与|和|及)工况|体?网格|工况)(?:上|中)?","$1");
                if(CodexAssistant.onlyBoundedSolveAndReadback(run) || run.matches("(?iu)(?:请你|请|给我|帮我|麻烦你)?(?:先|再|继续|开始|启动|执行|进行|直接)?(?:气动仿真计算|气动计算|cfd计算|稳态求解|迭代计算|求解|续算|追加|计算|试算|试跑|迭代|跑|算)(?:一下|一次|一轮|测试|\\s*[0-9零〇一二两三四五六七八九十百千万]+\\s*步(?:迭代)?)?"))continue;
                if(saved.isEmpty())return false;
                if(c.matches("(?iu)(?:(?:来流|飞行)?(?:速度|马赫数)"+optional+")?(?:"+n+"\\s*(?:ma|mach|马赫)|(?:mach|ma|马赫数)"+optional+n+")") && same(saved,"mach",RecommendationContext.mach(c)))continue;
                if(c.matches("(?iu)(?:飞行)?(?:高度|海拔|altitude)"+optional+n+"\\s*(?:km|千米|m|米)") && same(saved,"altitude_m",RecommendationContext.altitude(c)))continue;
                if(c.matches("(?iu)(?:来流)?(?:迎角|攻角|aoa|alpha|α)"+optional+"[+负正−-]?"+n+"\\s*(?:°|度|deg|rad|degrees?|radians?)?") && same(saved,"angle_of_attack_deg",AeroIncidence.requestedDegrees(c)))continue;
                if(c.matches("(?iu)(?:来流方向|流向)?"+optional+"(?:[+-][xyz]|[xyz](?:正|负)(?:方向|向)?)(?:为流向|为来流方向)?") && RecommendationContext.flowAxis(c).equals(saved.get("flow_axis")))continue;
                if(c.matches("(?iu)(?:半模型?|全模型?|half[ -]?model|full[ -]?model)") && RecommendationContext.domainMode(c).equals(saved.get("domain_mode")))continue;
                return false;
            }
        }
        return true;
    }
    private static boolean same(Map<?,?> saved,String key,Double request){
        return request!=null && saved.get(key) instanceof Number n &&
            Math.abs(n.doubleValue()-request)<=Math.max(1e-9,Math.abs(request)*1e-9);
    }
}
