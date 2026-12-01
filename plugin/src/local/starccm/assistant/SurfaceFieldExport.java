package local.starccm.assistant;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import star.common.*;
import star.flow.PressureCoefficientFunction;

/** Export one named physical boundary per file so that every row has unambiguous provenance. */
final class SurfaceFieldExport {
    static final String ACTION = "export_surface_fields";
    static final String HELP = ACTION + ": id=当前 Boundary 的真实 ID, expected_state, reason, fields=[Pressure,PressureCoefficient]。每次选择一个实际物理边界。静压用 Pressure，绝对压力用 AbsolutePressure，Cp 用 PressureCoefficient，壁面 y+ 用 WallYplus。只选用户要求的列。filename 可选，仅 CSV 文件名。输出在目标 SIM 的 .ai-reports/exports 下。Lab 面中心坐标由 STAR 自动输出；导出任务不用运行求解或保存 SIM。结果含文件路径、数据行数、字段、迭代号与 Cp 基准。";
    private static final Set<String> ALLOWED = Set.of("Pressure","AbsolutePressure","PressureCoefficient","WallYplus");
    private static final Set<String> KEYS = Set.of("type","id","expected_state","reason","fields","filename");

    private SurfaceFieldExport() {}

    static boolean requested(String goal) {
        // Keep questions about the procedure and explicit prohibitions read-only.
        for (String clause : goal.toLowerCase(Locale.ROOT).split("[,，。；;!?！？\n]")) {
            if (clause.matches(".*(?:不要|不用|禁止|请勿|无需|不必|如何|怎么|是否|do not|don't|without|how to|how do i|can i|whether).*(?:导出|输出|写出|export|csv).*")) continue;
            if (clause.matches(".*(?:导出|写出|export|(?:保存|输出|写|存|生成|save|write|generate).*csv).*")) return true;
        }
        return false;
    }

    static boolean distributionRequested(String goal) {
        return requested(goal) && goal.matches("(?is).*(?:壁面|边界|面中心|每个面|逐面|分布|surface|boundary|wall|face cent(?:er|re)).*")
                && goal.matches("(?is).*(?:静压|压力|表压|pressure|\\bcp\\b|wall\\s*y\\+|壁面\\s*y\\+).*")
                && !goal.matches("(?is).*(?:监视器历史|迭代历史|monitor histor|residual histor).*");
    }

    static String missingSolution(Simulation sim) {
        if (sim.getSimulationIterator().getCurrentIteration() == 0 && !sim.getSolution().isInitialized())
            return "未读到可采样的解场：当前迭代为 0，解尚未初始化，无法导出壁面数据。";
        return "";
    }

    static void validate(Simulation sim, Boundary boundary, Map<?,?> action) throws IOException {
        if (!KEYS.containsAll(action.keySet())) throw new IOException(HELP);
        if (!(action.get("fields") instanceof List<?> fields) || fields.isEmpty()
                || fields.stream().anyMatch(v -> !(v instanceof String) || !ALLOWED.contains(v))
                || new HashSet<>(fields).size() != fields.size()) throw new IOException(HELP);
        if (fields.contains("WallYplus") && !(boundary.getBoundaryType() instanceof WallBoundary))
            throw new IOException("WallYplus 需要有网格面的壁面边界。");
        if (action.containsKey("filename") && !(action.get("filename") instanceof String name && name.matches("[\\p{L}\\p{N}_-][\\p{L}\\p{N}_. -]{0,95}(?i:\\.csv)")))
            throw new IOException("请使用 CSV 文件名；输出目录由当前目标 SIM 确定。");
        String missing = missingSolution(sim);
        if (!missing.isEmpty()) throw new IOException(missing);
        for (Object name : fields) if (sim.getFieldFunctionManager().getFunction((String)name) == null)
            throw new IOException("当前物理配置没有场函数 " + name);
    }

    static Map<String,Object> execute(Simulation sim, Boundary b, Map<?,?> action, Path reports) throws Exception {
        validate(sim,b,action);
        FvRepresentation fv = sim.getRepresentationManager().getObjects().stream()
                .filter(FvRepresentation.class::isInstance).map(FvRepresentation.class::cast)
                .filter(rep -> rep.getPresentationName().equals(FvRepresentation.DEFAULT_NAME))
                .findFirst().orElseThrow(() -> new IOException("未找到当前体网格表示。"));
        FvRegion region = fv.getFvRegionManager().getFvRegion(b.getRegion());
        FvBoundary boundary = region == null ? null : region.getFvBoundaries().getFvBoundary(b);
        long faces = boundary == null ? 0 : boundary.getFaceCount();
        if (faces <= 0) throw new IOException("所选边界在体网格上的面数为 0，请选择有网格面的物理边界。");

        List<FieldFunction> fields = new ArrayList<>();
        Map<String,Object> result = new LinkedHashMap<>();
        for (Object key : (List<?>)action.get("fields")) {
            FieldFunction field = sim.getFieldFunctionManager().getFunction((String)key);
            fields.add(field);
            if (field instanceof PressureCoefficientFunction cp) {
                result.put("cp_reference_si", Map.of("pressure_Pa", cp.getReferencePressure().getSIValue(),
                        "density_kg_m3", cp.getReferenceDensity().getSIValue(), "velocity_m_s", cp.getReferenceVelocity().getSIValue()));
            }
        }
        Path exports = reports.resolve("exports");
        Files.createDirectories(exports);
        if (Files.isSymbolicLink(reports) || Files.isSymbolicLink(exports)) throw new IOException("导出目录不能为符号链接。");
        Path directory = Files.createTempDirectory(exports,"surface-");
        Path file = directory.resolve(action.containsKey("filename") ? (String)action.get("filename") : "surface-fields.csv");
        Path staging = directory.resolve(".pending.csv");
        boolean published = false;
        try {
            XyzInternalTable table = sim.getTableManager().createTable(XyzInternalTable.class);
            try {
                table.setRepresentation(fv);
                table.setCoordinateSystem(sim.getCoordinateSystemManager().getLabCoordinateSystem());
                table.getParts().setObjects(b);
                table.setExtractVertexData(false);
                table.setFieldFunctions(fields);
                if (!fv.equals(table.getRepresentation()) || table.getExtractVertexData()
                        || !table.getCoordinateSystem().equals(sim.getCoordinateSystemManager().getLabCoordinateSystem())
                        || !Set.copyOf(table.getParts().getObjects()).equals(Set.of(b))
                        || !new HashSet<>(table.getFieldFunctions()).equals(new HashSet<>(fields)))
                    throw new IOException("STAR 读回的边界、网格表示、采样位置或场函数与请求不同。");
                table.extract();
                table.export(staging.toString());
                result.putAll(verifyCsv(staging, faces, fields.size()));
            } finally {
                sim.getTableManager().removeObjects(table);
            }
            result.put("path",file.toString());
            result.put("relative_path",reports.getFileName().resolve(reports.relativize(file)).toString());
            result.put("fields",action.get("fields"));
            result.put("boundary",b.getQualifiedName());
            result.put("region",b.getRegion().getPresentationName());
            result.put("coordinate_system","Lab");
            result.put("sampling","boundary_face_centres");
            result.put("iteration",sim.getSimulationIterator().getCurrentIteration());
            Files.move(staging,file);
            published=true;
            return result;
        } finally {
            if (!published) {
                Files.deleteIfExists(staging);
                Files.deleteIfExists(file);
                Files.deleteIfExists(directory);
            }
        }
    }

    static Map<String,Object> verifyCsv(Path file, long expectedRows, int fieldCount) throws IOException {
        if(expectedRows<=0 || fieldCount<=0)throw new IOException("所选边界或字段为空，没有可导出的采样点。");
        int columns=fieldCount+3;
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String header = reader.readLine();
            if (header == null || header.split(",",-1).length != columns) throw new IOException("STAR 返回的 CSV 列数与请求不同。");
            String[] labels=header.split(",",-1);
            double[] low=new double[fieldCount], high=new double[fieldCount];
            Arrays.fill(low,Double.POSITIVE_INFINITY);
            Arrays.fill(high,Double.NEGATIVE_INFINITY);
            long rows = 0;
            for (String line; (line=reader.readLine())!=null;) {
                String[] values=line.split(",",-1);
                if (values.length!=columns) throw new IOException("CSV 数据列缺失，行号 " + (rows+2));
                for (int i=0;i<columns;i++) {
                    double sample=Double.parseDouble(values[i]);
                    // STAR writes +/- DBL_MAX for missing samples on a remeshed case with retained history.
                    if (!Double.isFinite(sample) || Math.abs(sample)==Double.MAX_VALUE)
                        throw new IOException("当前网格上缺少有效采样值，未发布 CSV。列 "+labels[i]+"，行号 "+(rows+2));
                    if (i<fieldCount) {
                        low[i]=Math.min(low[i],sample);
                        high[i]=Math.max(high[i],sample);
                    }
                }
                rows++;
            }
            if (rows != expectedRows) throw new IOException("CSV 有 " + rows + " 行，所选边界有 " + expectedRows + " 个面。");
            Map<String,Object> ranges=new LinkedHashMap<>();
            for(int i=0;i<fieldCount;i++) ranges.put(labels[i].replace("\"",""),List.of(low[i],high[i]));
            return Map.of("rows",rows,"headers",header,"bytes",Files.size(file),"field_ranges",ranges);
        } catch (NumberFormatException invalid) {
            throw new IOException("STAR 导出的字段含非数值内容。",invalid);
        }
    }
}
