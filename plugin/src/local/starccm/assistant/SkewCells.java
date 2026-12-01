package local.starccm.assistant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import star.base.neo.DoubleVector;
import star.common.FieldFunction;
import star.common.FvRepresentation;
import star.common.Region;
import star.common.Simulation;
import star.common.XyzInternalTable;
import star.vis.ThresholdMode;
import star.vis.ThresholdPart;

/** Native, unsmoothed volume-cell samples. A shared bad face can affect two cells. */
final class SkewCells {
    static final double SCREEN = 90;
    private SkewCells() {}

    static Map<String,Object> inspect(Simulation sim, FvRepresentation mesh,
                                       List<Region> regions, double maximum) throws IOException {
        Map<String,Object> result = new LinkedHashMap<>();
        List<Map<String,Object>> locations = new ArrayList<>();
        long total = 0, severe = 0, prism = 0;
        double highest = Double.NEGATIVE_INFINITY;
        if (maximum >= SCREEN) {
            var functions = sim.getFieldFunctionManager();
            var angle = functions.getFunction("SkewnessAngle");
            boolean hasPrisms = functions.hasFunction("PrismLayerCells");
            List<FieldFunction> fields = new ArrayList<>(List.of(angle));
            if (hasPrisms) fields.add(functions.getFunction("PrismLayerCells"));
            for (Region region : regions) {
                ThresholdPart part = sim.getPartManager().createThresholdPart();
                try {
                    part.getInputParts().setObjects(region);
                    part.setFieldFunction(angle);
                    part.setRange(new DoubleVector(new double[]{SCREEN,181}));
                    part.setMode(ThresholdMode.BETWEEN_TAG);
                    Path file = Files.createTempFile("gostar-skew-", ".csv");
                    try {
                        XyzInternalTable table = sim.getTableManager().createTable(XyzInternalTable.class);
                        try {
                            table.setRepresentation(mesh);
                            table.setCoordinateSystem(sim.getCoordinateSystemManager().getLabCoordinateSystem());
                            table.setExtractVertexData(false);
                            table.getParts().setObjects(part);
                            table.setFieldFunctions(fields);
                            table.extract();
                            table.export(file.toString());
                        } finally { sim.getTableManager().removeObjects(table); }
                        var sample = summarize(file,region.getPresentationName(),hasPrisms);
                        long count = ((Number)sample.get("count")).longValue();
                        if (count==0) continue;
                        locations.add(sample);
                        total += count;
                        severe += ((Number)sample.get("at_least_120")).longValue();
                        if (hasPrisms) prism += ((Number)sample.get("prism_count")).longValue();
                        highest = Math.max(highest,((Number)sample.get("max_deg")).doubleValue());
                    } finally { Files.deleteIfExists(file); }
                } finally { sim.getPartManager().deletePart(part); }
            }
            if (total == 0 || Math.abs(highest-maximum)>1e-5) throw new IOException("高偏斜单元采样与原生最大偏斜角读数不一致");
            if (hasPrisms) result.put("prism_count",prism);
        }
        result.put("at_least_90",total);
        result.put("at_least_120",severe);
        result.put("regions",locations);
        return result;
    }

    static Map<String,Object> summarize(Path file,String region,boolean prisms) throws IOException {
        int i = prisms ? 2 : 1;
        long count=0, severe=0, layers=0;
        double max=-1;
        List<Double> worst=List.of();
        double[] lo={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
        double[] hi={Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        try (var reader=Files.newBufferedReader(file)) {
            String header=reader.readLine();
            if(header==null || !header.endsWith("\"X (m)\",\"Y (m)\",\"Z (m)\"") || header.split(",").length!=i+3)
                throw new IOException("STAR 未返回预期的米制体单元中心列");
            for(String line;(line=reader.readLine())!=null;) {
                String[] values=line.split(",",-1);
                if(values.length!=i+3)throw new IOException("偏斜单元样本列数不完整");
                double angle=Double.parseDouble(values[0]);
                if(!Double.isFinite(angle)||angle<SCREEN-1e-8||angle>180.00001)throw new IOException("阈值单元样本的偏斜角无效");
                if(angle<SCREEN)continue;
                double[] xyz=new double[3];
                for(int k=0;k<3;k++){
                    xyz[k]=Double.parseDouble(values[i+k]);
                    if(!Double.isFinite(xyz[k])||Math.abs(xyz[k])>=1e100)throw new IOException("偏斜单元的 Lab 坐标无效");
                    lo[k]=Math.min(lo[k],xyz[k]); hi[k]=Math.max(hi[k],xyz[k]);
                }
                if(angle>max+1e-9 || Math.abs(angle-max)<=1e-9 && (worst.isEmpty()
                        || xyz[0]<worst.get(0) || xyz[0]==worst.get(0) && (xyz[1]<worst.get(1)
                        || xyz[1]==worst.get(1) && xyz[2]<worst.get(2))))worst=List.of(xyz[0],xyz[1],xyz[2]);
                max=Math.max(max,angle);
                count++;
                if(angle>=120)severe++;
                if(prisms && Double.parseDouble(values[1])==1)layers++;
            }
        }
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("region",region);out.put("count",count);out.put("at_least_120",severe);
        if(prisms)out.put("prism_count",layers);
        if(count>0){
            out.put("max_deg",max);out.put("worst_lab_m",worst);
            out.put("min_lab_m",List.of(lo[0],lo[1],lo[2]));out.put("max_lab_m",List.of(hi[0],hi[1],hi[2]));
        }
        return out;
    }
}
