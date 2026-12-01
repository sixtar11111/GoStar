package local.starccm.assistant;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolve wind incidence before preview, so the journal, STAR and the verifier use one direction. */
final class AeroIncidence {
    private AeroIncidence() { }
    private static final String NAME = "(?:迎角|攻角|angle\\s+of\\s+attack|\\bAoA\\b|\\balpha\\b|α)";
    private static final String NUMBER = "([+负正\\-−]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+))";
    private static final String UNITS = "(°|度|degrees?\\b|deg\\b|rad(?:ians?)?\\b|弧度)";
    private static final Pattern ANGLE = Pattern.compile(NAME
        + "\\s*(?:(?:改为|改成|设为|设成|设置为|取|为|是|of|is|to|=|:|：)\\s*)?"
        + NUMBER + "\\s*" + UNITS + "?|" + NUMBER + "\\s*" + UNITS + "\\s*(?:的)?"
        + NAME + "|(?:零\\s*" + NAME + "|" + NAME + "\\s*(?:为|是|=)?零度?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIFT = Pattern.compile(
        "(?i)(?:升力(?:方向|轴)?|正迎角方向|lift(?: direction| axis)?)\\s*(?:为|是|沿|朝|向|取|is|=|:|：)?\\s*(?:Lab\\s*)?([+\\-−][xyz]|[xyz]\\s*[正负](?:向|方向)?)");
    private static final Pattern LITERAL_VECTOR = Pattern.compile(
        "(?i)(?:速度(?:矢量|向量|分量)|来流(?:向量|矢量|分量)|velocity(?:[_ ](?:vector|m_s))?|flow_direction)\\s*(?:为|是|=|:|：)?\\s*[\\[(（]");

    static Double requestedDegrees(String goal) {
        Double value = null;
        for (String clause : goal.split("[，,；;。！？!?\\n]")) {
            // A quoted example or a value explicitly excluded by the user cannot become a setpoint.
            if (clause.matches("(?is).*?(?:例如|比如|假如|假设|不要(?:设为|用|设置)|不采用|不用|for example|do not use|instead of).*")) continue;
            Matcher m = ANGLE.matcher(clause);
            while (m.find()) {
                String number = m.group(1) != null ? m.group(1) : m.group(3);
                String unit = m.group(1) != null ? m.group(2) : m.group(4);
                double v = number == null ? 0 : Double.parseDouble(number.replace('−','-').replace('负','-').replace('正','+'));
                value = unit != null && (unit.toLowerCase(Locale.ROOT).startsWith("rad") || unit.equals("弧度"))
                    ? Math.toDegrees(v) : v;
            }
        }
        return value;
    }

    private static double[] vector(Object raw) throws IOException {
        if (!(raw instanceof List<?> list) || list.size()!=3) throw new IOException("来流矢量须给出三个 Lab 分量。");
        double[] v=new double[3];
        for(int i=0;i<3;i++){
            if(!(list.get(i) instanceof Number n) || !Double.isFinite(n.doubleValue())) throw new IOException("来流分量须为有限数值。");
            v[i]=n.doubleValue();
        }
        if(!(norm(v)>0) || !Double.isFinite(norm(v)))throw new IOException("来流矢量长度无效。");
        return v;
    }

    private static double norm(double[] v) { return Math.hypot(Math.hypot(v[0],v[1]),v[2]); }

    static Map<?,?> resolve(Map<?,?> action,String goal) throws IOException {
        if(action.get("flow_direction") instanceof String token){
            String direction=token.strip().replace('−','-').toLowerCase(Locale.ROOT);
            if(!direction.matches("[+-][xyz]"))
                throw new IOException("来流方向请给出带符号的 Lab 轴或三个数值分量。");
            String main=action.containsKey("flow_axis")?String.valueOf(action.get("flow_axis")).strip().toLowerCase(Locale.ROOT):direction;
            if(!direction.equals(main))throw new IOException("来流方向 "+direction+" 与指定主流轴 "+main+" 不符。");
            var explicitAxis=new LinkedHashMap<Object,Object>(action);
            double[] components=new double[3];
            components["xyz".indexOf(direction.charAt(1))]=direction.charAt(0)=='+'?1:-1;
            explicitAxis.put("flow_axis",main);
            explicitAxis.put("flow_direction",List.of(components[0],components[1],components[2]));
            action=explicitAxis;
        }
        Double angle=requestedDegrees(goal);
        if(action.containsKey("angle_of_attack_deg")){
            if(!(action.get("angle_of_attack_deg") instanceof Number n) || !Double.isFinite(n.doubleValue()))
                throw new IOException("迎角须为有限的度数。");
            if(angle!=null && Math.abs(angle-n.doubleValue())>1e-5)
                throw new IOException("本轮指定迎角为 "+angle+"°，方案中的迎角与其不符。");
            angle=n.doubleValue();
        }
        if(angle==null)return action;
        if(!Double.isFinite(angle) || Math.abs(angle)>=90)throw new IOException("此轴向外流场要求迎角在 −90° 与 90° 之间。");
        String axis=String.valueOf(action.get("flow_axis")).toLowerCase(Locale.ROOT);
        if(!axis.matches("[+-][xyz]"))throw new IOException("计算迎角分量需要带正负号的主来流轴。");
        int forward="xyz".indexOf(axis.charAt(1)), sign=axis.charAt(0)=='+'?1:-1;
        boolean half=!"full".equals(action.get("domain_mode"));
        String sym=half?String.valueOf(action.get("symmetry_axis")).toLowerCase(Locale.ROOT):"";
        int normal=sym.matches("[xyz]")?"xyz".indexOf(sym):-1;
        String lift=action.containsKey("positive_incidence_axis")
            ? String.valueOf(action.get("positive_incidence_axis")).toLowerCase(Locale.ROOT) : "";
        Matcher specified=LIFT.matcher(goal);
        String userLift="";
        while(specified.find()){
            String v=specified.group(1).toLowerCase(Locale.ROOT).trim();
            userLift=v.matches("[+\\-−][xyz]")?v.replace('−','-'):(v.contains("负")?"-":"+")+v.charAt(0);
        }
        if(lift.matches("[xyz]")){
            int candidate="xyz".indexOf(lift.charAt(0));
            if(candidate==forward||candidate==normal)throw new IOException("正迎角轴应垂直主来流，并位于半模对称面内。");
            if(!userLift.isEmpty()){
                if(userLift.charAt(1)!=lift.charAt(0))throw new IOException("正迎角轴与用户指定的 "+userLift+" 不符。");
                lift=userLift;
            }else if(half&&normal>=0&&normal!=forward){
                lift="+"+lift; // same remaining positive Lab axis as the half-model default below
            }else{
                String inferred="";
                for(String key:List.of("flow_direction","velocity_m_s")){
                    if(!action.containsKey(key)||angle==0)continue;
                    double[] v=vector(action.get(key));
                    if(Math.abs(v[candidate])<=1e-12*norm(v))continue;
                    String fromVector=(Math.signum(v[candidate])==Math.signum(angle)?"+":"-")+lift;
                    if(!inferred.isEmpty()&&!inferred.equals(fromVector))throw new IOException("方向和速度对正迎角轴的符号给出矛盾结果。");
                    inferred=fromVector;
                }
                if(inferred.isEmpty())throw new IOException("请给出带正负号的正迎角轴，或提供可确定其方向的速度分量。");
                lift=inferred;
            }
        }
        if(!userLift.isEmpty()){
            if(!lift.isEmpty() && !lift.equals(userLift))throw new IOException("请按用户指定的正迎角轴 "+userLift+" 设置来流。");
            lift=userLift;
        }
        if(lift.isEmpty() && !half && forward==0 && (action.containsKey("flow_direction") || action.containsKey("velocity_m_s"))){
            // Standard Lab X–Z aircraft frame, confirmed by a supplied tilted vector.
            double[] v=vector(action.get(action.containsKey("velocity_m_s")?"velocity_m_s":"flow_direction"));
            if(Math.abs(v[2])>0 && Math.abs(v[1])<=norm(v)*1e-9)lift="+z";
        }
        if(lift.isEmpty() && half && normal>=0 && normal!=forward)lift="+"+"xyz".charAt(3-forward-normal);
        if(lift.isEmpty() && angle!=0)
            throw new IOException("全模的正迎角方向需要从当前模型、已有速度矢量或用户指定的升力方向确定。");
        int pitch=-1,up=1;
        if(!lift.isEmpty()){
            if(!lift.matches("[+-][xyz]"))throw new IOException("正迎角方向须为带符号的 Lab 轴。");
            pitch="xyz".indexOf(lift.charAt(1));up=lift.charAt(0)=='+'?1:-1;
            if(pitch==forward || pitch==normal)throw new IOException("正迎角轴应垂直主来流，并位于半模对称面内。");
        }
        var resolved=new LinkedHashMap<Object,Object>(action);
        resolved.put("angle_of_attack_deg",angle);
        if(pitch>=0)resolved.put("positive_incidence_axis",lift);
        double[] expected=new double[3];
        expected[forward]=sign*Math.cos(Math.toRadians(angle));
        if(pitch>=0)expected[pitch]=up*Math.sin(Math.toRadians(angle));
        double[] chosen=null;
        // A planner can mistake the chord axis for the final velocity. Replace that default,
        // but never reinterpret a user's explicit velocity components or a conflicting tilted vector.
        for(String key:List.of("flow_direction","velocity_m_s")){
            if(!action.containsKey(key))continue;
            double[] v=vector(action.get(key));double mag=norm(v);
            for(int i=0;i<3;i++)v[i]/=mag;
            double axial=v[forward]*sign;
            boolean purelyAxial=axial>0 && Math.abs(1-axial)<1e-12;
            double actual=pitch<0?Math.toDegrees(Math.acos(Math.max(-1,Math.min(1,axial)))):Math.toDegrees(Math.atan2(v[pitch]*up,axial));
            if(half && normal>=0 && Math.abs(v[normal])>1e-9)
                throw new IOException("所选速度穿过半模对称面，请检查来流分量。");
            if(Math.abs(actual-angle)>0.01 || (actual==0 && angle!=0 && purelyAxial)){
                if(!purelyAxial || LITERAL_VECTOR.matcher(goal).find())
                    throw new IOException("来流矢量给出的迎角为 "+String.format(Locale.ROOT,"%.3f",actual)+"°，与要求的 "+angle+"° 不符。");
                v=expected;
                if(key.equals("velocity_m_s"))resolved.put(key,List.of(v[0]*mag,v[1]*mag,v[2]*mag));
            }
            if(chosen!=null)for(int i=0;i<3;i++)if(Math.abs(v[i]-chosen[i])>1e-8)
                throw new IOException("来流方向与速度分量不一致，请统一提供迎角方向。");
            chosen=v;
        }
        if(chosen==null)chosen=expected;
        resolved.put("flow_direction",List.of(chosen[0],chosen[1],chosen[2]));
        return resolved;
    }
}
