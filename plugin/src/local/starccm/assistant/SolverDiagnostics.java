package local.starccm.assistant;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.regex.Pattern;
import star.base.report.Report;
import star.common.BoundaryInterface;
import star.common.InternalInterface;
import star.common.ResidualMonitor;
import star.common.Simulation;

/** Detect gross blow-up in active residual histories after a bounded solve.
 * The absence of this signal is deliberately not a convergence criterion. */
final class SolverDiagnostics {
    private SolverDiagnostics() {}

    static List<Report> requestedReports(Simulation sim,Map<?,?> action,String goal) throws IOException {
        var selected=new LinkedHashSet<Report>();
        var reports=sim.getReportManager().getObjects();
        if(action.containsKey("report_ids")){
            if(!(action.get("report_ids") instanceof List<?> ids)||ids.size()>32)
                throw new IOException("report_ids 需要当前 SIM 的报告 ID 列表，最多 32 项。");
            for(Object id:ids)selected.add(reports.stream().filter(r->r.getObjectKeyAsString().equals(id)).findFirst()
                    .orElseThrow(()->new IOException("指定的求解后读回报告不在当前 SIM 中，请核对报告 ID。")));
        }
        for(Report report:reports){
            String name=report.getPresentationName();
            if(!name.isBlank() && Pattern.compile("(?<![A-Za-z0-9_])"+Pattern.quote(name)+"(?![A-Za-z0-9_])").matcher(goal).find())
                selected.add(report);
        }
        return List.copyOf(selected);
    }

    static List<Map<String,Object>> reportValues(List<Report> reports) {
        var values=new ArrayList<Map<String,Object>>();
        for(Report report:reports){
            var row=new LinkedHashMap<String,Object>();row.put("name",report.getPresentationName());row.put("id",report.getObjectKeyAsString());
            try{
                double value=report.getReportMonitorValue();
                if(Double.isFinite(value)&&Math.abs(value)!=Double.MAX_VALUE){
                    row.put("value",value);
                    row.put("unit",report.getUnits()==null?"":report.getUnits().getPresentationName());
                }else row.put("status","nonfinite");
            }catch(RuntimeException failure){row.put("status","unavailable");}
            values.add(row);
        }
        return values;
    }

    static Map<String,Object> inspect(Simulation sim) {
        List<String> growing=new ArrayList<>(),nonfinite=new ArrayList<>(),unavailable=new ArrayList<>();
        Map<String,Object> residuals=new LinkedHashMap<>();
        for(ResidualMonitor monitor:sim.getMonitorManager().getResidualMonitors()){
            String name=monitor.getPresentationName();
            try{
                if(!monitor.getActive() || !monitor.getEnabled() || monitor.isEmpty())continue;
                double[] values=monitor.getPlotYValues();
                if(values.length==0){unavailable.add(name);continue;}
                String signal=signal(values);
                Map<String,Object> row=new LinkedHashMap<>();
                row.put("samples",values.length);
                double last=values[values.length-1];
                row.put("last",Double.isFinite(last)?last:"nonfinite");
                int window=Math.min(25,values.length);
                double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
                for(int i=values.length-window;i<values.length;i++){min=Math.min(min,values[i]);max=Math.max(max,values[i]);}
                if(Double.isFinite(min)&&Double.isFinite(max)){
                    row.put("tail_samples",window);row.put("tail_min",min);row.put("tail_max",max);
                }
                row.put("signal",signal);residuals.put(name,row);
                if("nonfinite".equals(signal))nonfinite.add(name);
                if("sustained_growth".equals(signal))growing.add(name);
            }catch(RuntimeException ex){unavailable.add(name);}
        }
        boolean alarm=!nonfinite.isEmpty() || growing.size()>=2;
        List<Map<String,Object>> interfaces=new ArrayList<>();
        List<String> notices=new ArrayList<>();
        for(Object obj:sim.getInterfaceManager().getObjects()) {
            if(!(obj instanceof BoundaryInterface link) || !(link.getInterfaceType() instanceof InternalInterface))continue;
            String name=link.getPresentationName();
            try {
                boolean joined=link.isIntersected();
                double a=link.getPercentAreaMatched0(),b=link.getPercentAreaMatched1();
                if(!joined || !Double.isFinite(a) || !Double.isFinite(b)) {
                    interfaces.add(Map.of("name",name,"status","match_unverified"));
                    notices.add("内部流体界面“"+name+"”的面积匹配尚未核实。");
                    continue;
                }
                interfaces.add(Map.of("name",name,"side0_percent",a,"side1_percent",b));
                if(Math.min(a,b)<99)notices.add(String.format(Locale.ROOT,
                    "内部界面“%s”两侧面积匹配率 %.2f%% / %.2f%%；请核对未耦合面的位置及通量。",name,a,b));
            } catch(RuntimeException ex) {
                interfaces.add(Map.of("name",name,"status","read_failed"));
                notices.add("内部流体界面“"+name+"”面积匹配率读取失败。");
            }
        }
        return Map.of("requires_review",alarm,"residuals",residuals,"sustained_growth",growing,
            "nonfinite",nonfinite,"unavailable",unavailable,"convergence_established",false,
            "internal_interfaces",interfaces,"notices",notices);
    }

    static String signal(double[] values) {
        int end=values.length, start=Math.max(0,end-5);
        for(int i=start;i<end;i++)if(!Double.isFinite(values[i]))return "nonfinite";
        if(end<25)return "insufficient_history";
        // Compare like-for-like values of each monitor. Ignore a tiny initial
        // residual and require sustained growth in more than one equation.
        double baseline=1;
        for(int i=0;i<Math.min(20,start);i++)
            if(Double.isFinite(values[i]))baseline=Math.max(baseline,Math.abs(values[i]));
        for(int i=start;i<end;i++)if(Math.abs(values[i])/baseline<1e4)return "no_gross_growth_detected";
        return "sustained_growth";
    }
}
