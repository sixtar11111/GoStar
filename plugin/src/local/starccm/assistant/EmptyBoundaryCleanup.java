package local.starccm.assistant;

import java.io.IOException;
import java.util.*;
import star.base.neo.*;
import star.common.*;
import star.meshing.*;
import star.vis.*;

/** Removes only proven unused boundaries. It never moves faces or remeshes. */
final class EmptyBoundaryCleanup {
    private EmptyBoundaryCleanup() { }

    static boolean requested(String goal) {
        if(goal.matches("(?is).*(?:不要|禁止|不得|别|无需|不需要|不允许|暂不|不)(?:再|自动|进行|执行|任何|本次|当前|\\s)*(?:清理|删除|移除|去掉|删去).*"))return false;
        if(goal.matches("(?is).*(?:do not|don't|never)\\s+(?:automatically\\s+)?(?:clean|remove|delete).*"))return false;
        return goal.matches("(?is).*(清理|删除|移除|去掉|删去|clean|remove|delete).*");
    }

    static Map<String,Object> execute(Simulation sim,Region region,Set<String> candidates,Set<String> protectedIds)throws IOException {
        return execute(sim,region,candidates,protectedIds,false);
    }
    static Map<String,Object> execute(Simulation sim,Region region,Set<String> candidates,Set<String> protectedIds,boolean detachDisplays)throws IOException {
        if(!sim.getRegionManager().getRegions().contains(region))throw new IOException("目标区域不属于当前仿真");
        if(sim.getSimulationIterator().isIterating())throw new IOException("求解进行中，不能清理边界");
        int iteration=sim.getSimulationIterator().getCurrentIteration();
        Map<String,Long> cells=cellCounts(sim);
        Map<String,Boolean> meshDirty=meshDirty(sim);
        Map<String,String> surviving=new LinkedHashMap<>();
        for(Boundary b:region.getBoundaryManager().getBoundaries())surviving.put(b.getObjectKeyAsString(),definition(b));
        List<Map<String,Object>> removed=new ArrayList<>(),kept=new ArrayList<>(),referenceUpdates=new ArrayList<>();
        List<ClientServerObject> consumers=new ArrayList<>();
        consumers.addAll(sim.getPartManager().getObjects());consumers.addAll(sim.getReportManager().getObjects());
        for(Scene sc:sim.getSceneManager().getScenes())consumers.addAll(sc.getDisplayerManager().getObjects());
        for(Boundary boundary:new ArrayList<>(region.getBoundaryManager().getBoundaries())) {
            String id=boundary.getObjectKeyAsString();
            if((candidates!=null&&!candidates.contains(id))||protectedIds.contains(id))continue;
            if(!boundary.getPartSurfaceGroup().getObjects().isEmpty())continue;
            Map<String,Object> row=new LinkedHashMap<>();row.put("id",id);row.put("name",boundary.getPresentationName());
            List<String> reasons=new ArrayList<>();
            if(boundary.isInternallyManaged()||boundary.isOwnedByOther())reasons.add("STAR管理或其他对象所有");
            if(!boundary.getDependentInterfaces().isEmpty())reasons.add("参与接口");
            if(boundary.getPartSurfaceGroup().hasQuery())reasons.add("动态几何查询");
            try {
                Map<String,Long> faces=faceCounts(sim,boundary);row.put("mesh_face_counts",faces);
                if(faces.values().stream().anyMatch(v->v!=0))reasons.add("仍有网格面");
            }catch(RuntimeException e){reasons.add("网格面数未能读回："+e.getClass().getSimpleName());}
            List<PartDisplayer> displays=new ArrayList<>();
            for(ClientServerObject consumer:consumers) {
                PartGroup group=ExtendedActions.partGroup(consumer);
                if(group!=null&&group.getObjects().contains(boundary)) {
                    if(detachDisplays&&consumer instanceof PartDisplayer&&group.getQuery()==null)displays.add((PartDisplayer)consumer);
                    else reasons.add("被选择："+consumer.getPresentationName());
                }
            }
            for(ClientServerObject ref:boundary.getReferences()) {
                if(ref==region||ref==boundary.getManager())continue;
                if(ref instanceof FvBoundary&&Objects.equals(((FvBoundary)ref).getBoundary(),boundary))continue;
                if(displays.contains(ref))continue;
                reasons.add("被引用："+ref.getPresentationName());
            }
            if(!reasons.isEmpty()){row.put("reasons",new ArrayList<>(new LinkedHashSet<>(reasons)));kept.add(row);continue;}
            for(PartDisplayer display:displays) {
                PartGroup group=display.getInputParts();List<NamedObject> before=new ArrayList<>(group.getObjects()),remaining=new ArrayList<>(before);remaining.remove(boundary);
                if(group.getQuery()!=null)throw new IOException("清理期间显示器选择变为动态查询");
                group.setObjects(remaining);sim.getServer().getClientNotifyHandler().processCommandQueue(true);
                if(!new HashSet<>(group.getObjects()).equals(new HashSet<>(remaining)))throw new IOException("解除空边界显示引用后，其他选面读回不一致");
                referenceUpdates.add(Map.of("displayer_id",display.getObjectKeyAsString(),"displayer_name",display.getPresentationName(),"removed_boundary_id",id,"removed_boundary_name",row.get("name"),"remaining_selection_ids",remaining.stream().map(NamedObject::getObjectKeyAsString).toList()));
            }
            if(!boundary.getPartSurfaceGroup().getObjects().isEmpty()||boundary.getPartSurfaceGroup().hasQuery()
                ||faceCounts(sim,boundary).values().stream().anyMatch(v->v!=0))throw new IOException("清理期间边界状态变化，已停止："+boundary.getPresentationName());
            region.getBoundaryManager().removeBoundaries(new Vector<>(List.of(boundary)));
            sim.getServer().getClientNotifyHandler().processCommandQueue(true);
            if(region.getBoundaryManager().getBoundaries().stream().anyMatch(b->b.getObjectKeyAsString().equals(id)))throw new IOException("删除空边界后仍存在："+row.get("name"));
            surviving.remove(id);removed.add(row);
        }
        Map<String,String> after=new LinkedHashMap<>();for(Boundary b:region.getBoundaryManager().getBoundaries())after.put(b.getObjectKeyAsString(),definition(b));
        if(!surviving.equals(after)||!cells.equals(cellCounts(sim))||!meshDirty.equals(meshDirty(sim))||iteration!=sim.getSimulationIterator().getCurrentIteration())throw new IOException("空边界清理后，保留边界、网格单元数、更新状态或迭代数出现变化");
        Map<String,Object> result=new LinkedHashMap<>();result.put("region_id",region.getObjectKeyAsString());result.put("removed",removed);result.put("removed_count",removed.size());result.put("kept_empty",kept);result.put("kept_empty_count",kept.size());result.put("preserved_boundary_ids",new ArrayList<>(after.keySet()));result.put("cell_counts_before",cells);result.put("cell_counts_after",cellCounts(sim));result.put("iteration_before",iteration);result.put("iteration_after",iteration);result.put("meshing_executed",false);result.put("solver_executed",false);
        result.put("reference_updates",referenceUpdates);return result;
    }

    static Map<String,Long> faceCounts(Simulation sim,Boundary boundary) {
        Map<String,Long> result=new LinkedHashMap<>();
        for(FvRepresentation rep:sim.getRepresentationManager().getObjectsOf(FvRepresentation.class))
            for(FvRegion region:rep.getFvRegionManager().getObjects())if(Objects.equals(region.getRegion(),boundary.getRegion()))
                for(FvBoundary b:region.getFvBoundaries().getObjects())if(Objects.equals(b.getBoundary(),boundary)) {
                    result.put(rep.getObjectKeyAsString()+":faces",b.getFaceCount());
                    result.put(rep.getObjectKeyAsString()+":original_faces",b.getOriginalFaceCount());
                }
        return result;
    }
    private static Map<String,Long> cellCounts(Simulation sim) {
        Map<String,Long> result=new LinkedHashMap<>();for(FvRepresentation rep:sim.getRepresentationManager().getObjectsOf(FvRepresentation.class))result.put(rep.getObjectKeyAsString(),rep.getCellCount());return result;
    }
    private static Map<String,Boolean> meshDirty(Simulation sim) {
        Map<String,Boolean> result=new LinkedHashMap<>();if(sim.has(MeshOperationManager.class)!=null)for(MeshOperation op:sim.get(MeshOperationManager.class).getObjects())result.put(op.getObjectKeyAsString(),op.isDirty());return result;
    }
    private static String definition(Boundary b) {
        List<String> ids=new ArrayList<>();for(PartSurface p:b.getPartSurfaceGroup().getObjects())ids.add(p.getObjectKeyAsString());Collections.sort(ids);
        return b.getPresentationName()+"|"+b.getBoundaryType().getClass().getName()+"|"+ids+"|"+String.valueOf(b.getPartSurfaceGroup().getQuery());
    }
}
