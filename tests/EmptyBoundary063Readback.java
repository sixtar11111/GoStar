package local.starccm.assistant;
import java.util.*;
import java.nio.file.*;
import star.common.*;

public final class EmptyBoundary063Readback {
 public static void run(Simulation s,Path dir)throws Exception {
  Files.createDirectories(dir);Map<?,?> receipt=(Map<?,?>)CodexAssistant.parseJson(Files.readString(dir.getParent().resolve("crm-copy/cleanup-receipt.json")));
  long cells=((Number)receipt.get("cell_count")).longValue();int iteration=((Number)receipt.get("iteration")).intValue();
  if(((FvRepresentation)s.getRepresentationManager().getObject("Volume Mesh")).getCellCount()!=cells||s.getSimulationIterator().getCurrentIteration()!=iteration)throw new AssertionError("saved mesh/iteration differ");
  Set<String> expected=new HashSet<>();for(Object id:((Map<?,?>)receipt.get("before")).keySet())expected.add(String.valueOf(id));
  for(Object raw:(List<?>)receipt.get("cleanup"))for(Object deleted:(List<?>)((Map<?,?>)raw).get("removed"))expected.remove(String.valueOf(((Map<?,?>)deleted).get("id")));
  Set<String> actual=new HashSet<>();for(Region r:s.getRegionManager().getRegions())for(Boundary b:r.getBoundaryManager().getBoundaries()){actual.add(b.getObjectKeyAsString());Map<?,?> before=(Map<?,?>)((Map<?,?>)receipt.get("before")).get(b.getObjectKeyAsString());if(before==null||!b.getPresentationName().equals(before.get("name"))||!b.getBoundaryType().getClass().getName().equals(before.get("type"))||b.getPartSurfaceGroup().getObjects().size()!=((Number)before.get("surface_count")).intValue())throw new AssertionError("surviving boundary changed");}
  if(!actual.equals(expected))throw new AssertionError("persisted boundary membership differs");
  Files.writeString(dir.resolve("result.txt"),"PASS independent reopen; actual boundary deletion retained, surviving boundary types/selections and "+cells+" cells retained; iteration="+iteration+"; no save or solver\n");
 }
}
