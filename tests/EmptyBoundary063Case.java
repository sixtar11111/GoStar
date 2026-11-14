package local.starccm.assistant;
import java.util.*;
import java.nio.file.*;
import star.common.*;
import star.base.neo.*;
import star.meshing.*;

/** Applies the release action only to a copied, already-meshed customer case. */
public final class EmptyBoundary063Case {
 public static void run(Simulation s,Path dir)throws Exception {
  Files.createDirectories(dir);Map<String,Object> evidence=new LinkedHashMap<>();int iteration=s.getSimulationIterator().getCurrentIteration();long cells=((FvRepresentation)s.getRepresentationManager().getObject("Volume Mesh")).getCellCount();
  Map<String,Object> before=new LinkedHashMap<>();for(Region r:s.getRegionManager().getRegions())for(Boundary b:r.getBoundaryManager().getBoundaries())before.put(b.getObjectKeyAsString(),Map.of("name",b.getPresentationName(),"type",b.getBoundaryType().getClass().getName(),"surface_count",b.getPartSurfaceGroup().getObjects().size(),"mesh_faces",EmptyBoundaryCleanup.faceCounts(s,b)));
  Map<String,Boolean> dirty=new LinkedHashMap<>();for(MeshOperation op:s.get(MeshOperationManager.class).getObjects())dirty.put(op.getObjectKeyAsString(),op.isDirty());
  List<Map<String,Object>> receipts=new ArrayList<>();for(Region region:s.getRegionManager().getRegions()){
   SimulationActions actions=new SimulationActions(s);actions.refresh();Map<String,Object> a=new LinkedHashMap<>();a.put("type","cleanup_empty_boundaries");a.put("id",region.getObjectKeyAsString());a.put("expected_state",actions.expectedState(region.getObjectKeyAsString()));a.put("reason","清理此CRM副本的空边界");actions.validate(a,"清理当前区域的空边界，保留网格和所有工况，不重新划网格，不求解");receipts.add(actions.execute(a));
  }
  if(receipts.stream().mapToInt(x->((Number)x.get("removed_count")).intValue()).sum()==0)throw new AssertionError("CRM source has known leftover boundaries but none were removed");
  for(MeshOperation op:s.get(MeshOperationManager.class).getObjects())if(dirty.get(op.getObjectKeyAsString())!=op.isDirty())throw new AssertionError("mesh dirty state changed");
  if(iteration!=s.getSimulationIterator().getCurrentIteration()||cells!=((FvRepresentation)s.getRepresentationManager().getObject("Volume Mesh")).getCellCount())throw new AssertionError("cells/iteration changed");
  evidence.put("before",before);evidence.put("cleanup",receipts);evidence.put("cell_count",cells);evidence.put("iteration",iteration);evidence.put("solver_steps_executed",0);evidence.put("meshing_executed",false);
  s.saveState(dir.resolve("test_6_cleaned.sim").toString());Files.writeString(dir.resolve("cleanup-receipt.json"),ConfigurationEngine.json(evidence));Files.writeString(dir.resolve("result.txt"),"PASS CRM copied case cleaned; cells="+cells+"; iteration="+iteration+"; no meshing/CFD\n");
 }
}
