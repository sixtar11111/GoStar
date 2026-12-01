package local.starccm.assistant;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import star.common.*;
import star.meshing.*;

/** Add a cap to one free boundary loop on an explicitly chosen side of a faceted solid. */
final class PlanarStlCap {
    static final String ACTION="cap_stl_symmetry_loop";
    static final String HELP=ACTION+": id=source MeshPart, expected_state, name=new geometric part, axis=x/y/z in Lab, "
        +"plane_m=coordinate in metres, tolerance_m=positive distance to plane. The source must lie on one side. "
        +"For an explicitly requested single flat end cap, axis=auto (omit plane_m/tolerance_m) detects one unambiguous axis-aligned end rim. If several exist, choose its measured plane explicitly. Preserve other openings. Use the returned output_id as input to the subsequent wrapper.";
    static final String ORIGINAL_ID = "GoStarPlanarCapSourceId";
    private final Simulation sim;
    private final MeshPart source;
    private final String name;
    private final int axis;
    private final double plane,tolerance;

    PlanarStlCap(Simulation sim,MeshPart source,Map<?,?> args) throws IOException {
        this.sim=sim;this.source=source;
        name=ExtendedActions.name(args);
        ExtendedActions.unique(name,sim.get(SimulationPartManager.class).getLeafParts());
        if ("auto".equals(args.get("axis"))) {
            if (args.containsKey("plane_m") || args.containsKey("tolerance_m"))
                throw new IOException("自动识别切口时请省略平面和公差；指定平面时请填写 Lab 轴。");
            axis=-1; plane=0; tolerance=0; return;
        }
        axis=List.of("x","y","z").indexOf(String.valueOf(args.get("axis")).toLowerCase(Locale.ROOT));
        if(axis<0 || !(args.get("plane_m") instanceof Number n) || !Double.isFinite(n.doubleValue()))
            throw new IOException("需要 Lab 轴和有限的平面坐标（m）");
        plane=n.doubleValue();tolerance=ExtendedActions.positive(args.get("tolerance_m"));
    }

    private PlanarStlCap(int axis, double plane, double tolerance) {
        this.sim=null; this.source=null; this.name=null;
        this.axis=axis; this.plane=plane; this.tolerance=tolerance;
    }
    private static final class InvalidRim extends IOException {
        InvalidRim(String message) { super(message); }
    }
    record Point(float x,float y,float z){
        double at(int k){return k==0?x:k==1?y:z;}
    }
    record Edge(int a,int b){
        static Edge of(int a,int b){return new Edge(Math.min(a,b),Math.max(a,b));}
    }
    private Point read(ByteBuffer b) throws IOException {
        float x=b.getFloat(),y=b.getFloat(),z=b.getFloat();
        if(!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(z))throw new IOException("STL 包含非有限坐标");
        return new Point(x==0?0:x,y==0?0:y,z==0?0:z);
    }
    private double cross(Point a,Point b,Point c){
        int u=(axis+1)%3,v=(axis+2)%3;
        return (b.at(u)-a.at(u))*(c.at(v)-a.at(v))-(b.at(v)-a.at(v))*(c.at(u)-a.at(u));
    }
    private static boolean between(double a,double b,double c){return Math.min(a,b)<=c && c<=Math.max(a,b);}
    private boolean onSegment(Point a,Point b,Point c){
        int u=(axis+1)%3,v=(axis+2)%3;
        return cross(a,b,c)==0 && between(a.at(u),b.at(u),c.at(u)) && between(a.at(v),b.at(v),c.at(v));
    }
    private boolean intersects(Point a,Point b,Point c,Point d){
        if(onSegment(a,b,c)||onSegment(a,b,d)||onSegment(c,d,a)||onSegment(c,d,b))return true;
        return Math.signum(cross(a,b,c))*Math.signum(cross(a,b,d))<0 && Math.signum(cross(c,d,a))*Math.signum(cross(c,d,b))<0;
    }
    private List<Point[]> triangulate(List<Point> loop,int outward) throws IOException {
        int count=loop.size();
        double signed=0;
        for(int i=0;i<count;i++){
            Point a=loop.get(i),b=loop.get((i+1)%count);
            signed+=cross(loop.get(0),a,b);
            for(int j=i+2;j<count;j++){
                if(i==0 && j==count-1)continue;
                if(intersects(a,b,loop.get(j),loop.get((j+1)%count)))throw new InvalidRim("平面开边投影自交，无法确定封口内部");
            }
        }
        if(signed==0)throw new InvalidRim("开边环投影面积为零");
        if(Math.signum(signed)!=outward)Collections.reverse(loop);
        List<Point[]> tris=new ArrayList<>();
        while(loop.size()>3){
            boolean found=false;
            for(int i=0;i<loop.size();i++){
                Point a=loop.get((i+loop.size()-1)%loop.size()),b=loop.get(i),c=loop.get((i+1)%loop.size());
                if(outward*cross(a,b,c)<=0)continue;
                boolean occupied=false;
                for(Point p:loop){
                    if(p==a||p==b||p==c)continue;
                    if(outward*cross(a,b,p)>=0 && outward*cross(b,c,p)>=0 && outward*cross(c,a,p)>=0){occupied=true;break;}
                }
                if(occupied)continue;
                tris.add(new Point[]{a,b,c});loop.remove(i);found=true;break;
            }
            if(!found)throw new InvalidRim("封口三角化失败，检查重叠或退化的平面边");
        }
        if(outward*cross(loop.get(0),loop.get(1),loop.get(2))<=0)throw new InvalidRim("封口出现退化三角形");
        tris.add(loop.toArray(Point[]::new));
        return tris;
    }
    private record Cap(long original, int sides, int outward, List<Point[]> faces, double area) { }
    private Cap analyze(Path file, boolean discovery) throws IOException {
        var pointIds=new HashMap<Point,Integer>();
        var points=new ArrayList<Point>();
        var counts=new HashMap<Edge,Integer>();
        long original; double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
        try(var in=new BufferedInputStream(Files.newInputStream(file))){
            byte[] h=in.readNBytes(84);
            if(h.length!=84)throw new IOException("STL 头部不完整");
            original=Integer.toUnsignedLong(ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getInt(80));
            if(Files.size(file)!=84+50*original)throw new IOException("STL 面数不匹配");
            byte[] rec=new byte[50];var b=ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN);
            int[] ids=new int[3];
            for(long n=0;n<original;n++){
                if(in.readNBytes(rec,0,50)!=50)throw new EOFException();
                b.position(12);
                for(int i=0;i<3;i++){
                    Point p=read(b);double z=p.at(axis)-plane;lo=Math.min(lo,z);hi=Math.max(hi,z);
                    ids[i]=-1;
                    if(Math.abs(z)<=tolerance){
                        Integer id=pointIds.get(p);
                        if(id==null){id=points.size();points.add(p);pointIds.put(p,id);}
                        ids[i]=id;
                    }
                }
                for(int i=0;i<3;i++){
                    int j=(i+1)%3;
                    if(ids[i]>=0&&ids[j]>=0&&ids[i]!=ids[j])counts.merge(Edge.of(ids[i],ids[j]),1,Integer::sum);
                }
            }
        }
        boolean pos=hi>tolerance,neg=lo< -tolerance;
        if(pos==neg)throw new InvalidRim("输入须位于指定平面的一侧且具有厚度");
        var neighbors=new LinkedHashMap<Integer,List<Integer>>();
        for(var e:counts.entrySet()){
            if(e.getValue()>2)throw new InvalidRim("指定平面上存在非流形边");
            if(e.getValue()!=1)continue;
            int a=e.getKey().a(),b=e.getKey().b();
            neighbors.computeIfAbsent(a,k->new ArrayList<>()).add(b);
            neighbors.computeIfAbsent(b,k->new ArrayList<>()).add(a);
        }
        if(neighbors.size()<3 || neighbors.values().stream().anyMatch(adj->adj.size()!=2))
            throw new InvalidRim("指定平面未找到完整的自由边环");
        int start=neighbors.keySet().iterator().next(),current=start,previous=-1;
        List<Point> loop=new ArrayList<>();
        do{
            loop.add(points.get(current));var adj=neighbors.get(current);
            int next=adj.get(0)==previous?adj.get(1):adj.get(0);
            previous=current;current=next;
        }while(current!=start);
        if(loop.size()!=neighbors.size())throw new InvalidRim("指定平面有多条边环，需要明确区分外缘和孔");
        int sides=loop.size(),outward=pos?-1:1;
        if(discovery && sides>512){
            double signed=0;
            for(int i=1;i+1<sides;i++)signed+=cross(loop.get(0),loop.get(i),loop.get(i+1));
            return new Cap(original,sides,outward,List.of(),Math.abs(signed)*.5);
        }
        var faces=triangulate(loop,outward); double area=0;
        for(Point[] f:faces)area+=Math.abs(cross(f[0],f[1],f[2]))*.5;
        return new Cap(original,sides,outward,faces,area);
    }
    static List<Map<String,Object>> openings(Path file) throws IOException {
        double[] low={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
        double[] high={Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        try(var in=new BufferedInputStream(Files.newInputStream(file))) {
            byte[] header=in.readNBytes(84);
            if(header.length!=84) throw new IOException("STL 头部不完整");
            long n=Integer.toUnsignedLong(ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(80));
            if(n==0 || Files.size(file)!=84+50*n)throw new IOException("STL 面数不匹配");
            byte[] record=new byte[50]; var b=ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN);
            for(long i=0;i<n;i++){
                if(in.readNBytes(record,0,50)!=50)throw new EOFException();
                b.position(12);
                for(int v=0;v<3;v++)for(int k=0;k<3;k++){
                    float x=b.getFloat();
                    if(!Float.isFinite(x))throw new IOException("STL 包含非有限坐标");
                    low[k]=Math.min(low[k],x); high[k]=Math.max(high[k],x);
                }
            }
        }
        var found=new ArrayList<Map<String,Object>>();
        for(int k=0;k<3;k++) for(double end:new double[]{low[k], high[k]}) {
            double span=high[k]-low[k];
            double tol=Math.max(2.*Math.ulp((float)end),span*1e-7);
            if(span<=4*tol)continue;
            var planar=new PlanarStlCap(k,end,tol);
            try {
                Cap cap=planar.analyze(file,true);
                found.add(Map.of("axis",List.of("x","y","z").get(k),"plane_m",end,"tolerance_m",tol,
                    "boundary_edges",cap.sides(),"verified_simple",!cap.faces().isEmpty(),"projected_cap_area_m2",cap.area()));
            } catch(InvalidRim ignored) { /* This extent has no single simple end loop. */ }
        }
        return found;
    }
    private Map<String,Object> append(Path file) throws IOException {
        if(axis<0){
            var found=openings(file);
            if(found.size()!=1 || !Boolean.TRUE.equals(found.get(0).get("verified_simple")))throw new IOException("识别到 "+found.size()+" 个可单独封闭的轴向端面，请指定切口的 Lab 轴、坐标与公差。候选 "+found);
            var f=found.get(0);
            return new PlanarStlCap(List.of("x","y","z").indexOf(f.get("axis")),
                ((Number)f.get("plane_m")).doubleValue(),((Number)f.get("tolerance_m")).doubleValue()).append(file);
        }
        Cap cap=analyze(file,false);
        var faces=cap.faces(); long original=cap.original(); int outward=cap.outward();
        double area=cap.area();
        try(var out=new RandomAccessFile(file.toFile(),"rw")){
            if(original+faces.size()>0xffffffffL)throw new IOException("面数超出二进制 STL 的范围");
            out.seek(80);out.writeInt(Integer.reverseBytes((int)(original+faces.size())));out.seek(out.length());
            var record=ByteBuffer.allocate(50).order(ByteOrder.LITTLE_ENDIAN);
            for(var face:faces){
                record.clear();
                for(int i=0;i<3;i++)record.putFloat(i==axis?outward:0);
                for(Point p:face)record.putFloat(p.x()).putFloat(p.y()).putFloat(p.z());
                record.putShort((short)0);out.write(record.array());

            }
        }
        var result=new LinkedHashMap<String,Object>();result.put("source_triangles",original);
        result.put("axis",List.of("x","y","z").get(axis));result.put("plane_m",plane);result.put("boundary_edges",cap.sides());result.put("cap_triangles",faces.size());result.put("projected_cap_area_m2",area);
        return result;
    }
    Map<String,Object> create() throws IOException {
        Path file=Files.createTempFile("gostar-planar-cap-",".stl");
        var pm=sim.get(SimulationPartManager.class);
        MeshPart imported=null;
        try{
            source.exportStlPart(file.toString(),true);
            var r=append(file);
            var existing=new HashSet<>(pm.getLeafParts());
            sim.get(PartImportManager.class).importStlPart(file.toString(),"OneSurface",
                (Units)sim.getUnitsManager().getObject("m"),true,1e-8,false,false);
            var created=new ArrayList<>(pm.getLeafParts());created.removeAll(existing);
            var result=RotorAssembly.only(created,MeshPart.class,"封口后的部件");
            imported=result;
            if(result.getTriangleCount()!=((Number)r.get("source_triangles")).longValue()+((Number)r.get("cap_triangles")).longValue())
                throw new IOException("封口后实际面数与原件加新增三角形不符");
            result.setPresentationName(name);
            r.put("input_id",source.getObjectKeyAsString());r.put("output_id",result.getObjectKeyAsString());r.put("output_name",name);
            var meta=result.getMetaData().getDataTable();
            meta.put(ORIGINAL_ID,source.getObjectKeyAsString()); result.getMetaData().setDataTable(meta);
            return r;
        }catch(IOException|RuntimeException failure){
            if(imported!=null)pm.removeParts(List.of(imported));
            throw failure;
        }finally{Files.deleteIfExists(file);}
    }
}
