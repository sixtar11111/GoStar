package local.starccm.assistant;
import java.util.*;
import java.nio.file.*;
import star.common.*;
import star.meshing.*;
import star.base.neo.*;
import star.base.query.*;
import star.flow.ForceReport;
import star.vis.*;

/** Real half/full setup, mesh-bearing-boundary guard, references and repeat cleanup. */
public final class EmptyBoundary063Native {
 static int checks;
 static void ck(boolean v,String reason){checks++;if(!v)throw new AssertionError(reason);}
 static void flush(Simulation s){s.getServer().getClientNotifyHandler().processCommandQueue(true);}
 public static void run(Simulation s,Path dir)throws Exception {
  Files.createDirectories(dir);boolean full=dir.getFileName().toString().contains("full");Units m=(Units)s.getUnitsManager().getObject("m");
  SimpleBlockPart body=s.get(MeshPartFactory.class).createNewBlockPart(s.get(SimulationPartManager.class));body.setPresentationName("OriginalBody");body.getCorner1().setCoordinate(m,m,m,new DoubleVector(new double[]{0,full?-.4:0,-.05}));body.getCorner2().setCoordinate(m,m,m,new DoubleVector(new double[]{1,full?.4:.8,.05}));body.rebuildSimpleShapePart();flush(s);
  Map<String,Object> a=new LinkedHashMap<>();a.put("type","prepare_external_aero");a.put("id",s.getObjectKeyAsString());a.put("body_id",body.getObjectKeyAsString());a.put("mode","create");a.put("domain_mode",full?"full":"half");a.put("flow_axis","+x");a.put("symmetry_axis","y");a.put("symmetry_plane_m",0.);a.put("reference_length_m",1.);a.put("mach",.1);a.put("altitude_m",0.);a.put("target_yplus",1.);a.put("execute_mesh",false);a.put("domain_min_m",List.of(-2.,full?-3.:0.,-2.));a.put("domain_max_m",List.of(4.,3.,2.));a.put("base_size_m",.8);a.put("wing_target_m",.2);a.put("wing_min_m",.02);a.put("farfield_target_m",2.);a.put("maximum_cell_m",4.);a.put("nearfield_size_m",.3);a.put("prism_layers",6);a.put("first_layer_m",.002);a.put("growth_ratio",1.2);
  ExternalAeroWorkflow.validate(s,a,s);Map<String,Object> created=ExternalAeroWorkflow.execute(s,a,s);Files.writeString(dir.resolve("create.json"),ConfigurationEngine.json(created));
  Region r=s.getRegionManager().getRegions().iterator().next();ck(r.getBoundaryManager().getBoundaries().size()==(full?3:4),"auto-created empty boundaries remain");ck(((Number)((Map<?,?>)created.get("boundary_cleanup")).get("removed_count")).intValue()>0,"missing automatic deletion receipt");
  int triangles=body.getTriangleCount();a.put("mode","repair");a.put("execute_mesh",true);ExternalAeroWorkflow.validate(s,a,s);Map<String,Object> repaired=ExternalAeroWorkflow.execute(s,a,s);Files.writeString(dir.resolve("repair.json"),ConfigurationEngine.json(repaired));
  ck(r.getBoundaryManager().getBoundaries().size()==(full?3:4),"repair left generated empty boundaries");ck(body.getTriangleCount()==triangles,"source geometry changed");
  AutoMeshOperation mesh=null;for(MeshOperation op:s.get(MeshOperationManager.class).getObjects())if(op instanceof AutoMeshOperation)mesh=(AutoMeshOperation)op;
  ck(mesh!=null&&!mesh.isDirty(),"meshing did not complete");long cells=((FvRepresentation)s.getRepresentationManager().getObject("Volume Mesh")).getCellCount();ck(cells>0&&cells<50000,"small test mesh budget exceeded");
  Boundary live=r.getBoundaryManager().getBoundaries().stream().filter(b->b.getBoundaryType() instanceof WallBoundary).findFirst().orElseThrow();List<PartSurface> surfaces=new ArrayList<>(live.getPartSurfaceGroup().getObjects());live.getPartSurfaceGroup().setObjects(List.of());flush(s);
  ck(EmptyBoundaryCleanup.faceCounts(s,live).values().stream().anyMatch(v->v>0),"stale-grid fixture has no real mesh faces");Map<String,Object> guard=EmptyBoundaryCleanup.execute(s,r,Set.of(live.getObjectKeyAsString()),Set.of());ck(((Number)guard.get("removed_count")).intValue()==0,"deleted empty-selection boundary with real mesh faces");ck(!((List<?>)guard.get("kept_empty")).isEmpty(),"missing mesh-bearing refusal reason");live.getPartSurfaceGroup().setObjects(surfaces);flush(s);
  boolean beforeCleanupDirty=mesh.isDirty();
  Boundary unused=r.getBoundaryManager().createEmptyBoundary("Unused063"),referenced=r.getBoundaryManager().createEmptyBoundary("Referenced063"),protectedBoundary=r.getBoundaryManager().createEmptyBoundary("Protected063"),queried=r.getBoundaryManager().createEmptyBoundary("Queried063");
  ForceReport report=s.getReportManager().createReport(ForceReport.class);report.setPresentationName("EmptyBoundaryReference063");report.getParts().setObjects(List.of(referenced));
  Boundary displayed=r.getBoundaryManager().createEmptyBoundary("Displayed063");Scene scene=s.getSceneManager().createScene("Cleanup063");scene.setPresentationName("Cleanup063");PartDisplayer display=scene.getDisplayerManager().createPartDisplayer("KeepOtherFaces063");display.getInputParts().setObjects(List.of(displayed,live));flush(s);ck(display.getInputParts().getObjects().contains(displayed),"static display-reference fixture failed");
  queried.getPartSurfaceGroup().setQuery(new Query(new NamePredicate(NameOperator.Matches,"__NoMatchingSurface063__"),Query.STANDARD_MODIFIERS));flush(s);
  ck(report.getParts().getObjects().contains(referenced),"native report reference fixture failed");ck(queried.getPartSurfaceGroup().hasQuery()&&queried.getPartSurfaceGroup().getObjects().isEmpty(),"empty dynamic-query fixture failed");
  Map<String,Object> cleaned=EmptyBoundaryCleanup.execute(s,r,null,Set.of(protectedBoundary.getObjectKeyAsString()));Files.writeString(dir.resolve("guarded-cleanup.json"),ConfigurationEngine.json(cleaned));ck(((Number)cleaned.get("removed_count")).intValue()==1,"cleanup removed wrong number of unreferenced boundaries");
  ck(!r.getBoundaryManager().getBoundaries().contains(unused),"unused boundary remains");ck(r.getBoundaryManager().getBoundaries().contains(referenced)&&r.getBoundaryManager().getBoundaries().contains(protectedBoundary)&&r.getBoundaryManager().getBoundaries().contains(queried),"referenced/protected/query boundary removed");
  s.getReportManager().removeObjects(report);queried.getPartSurfaceGroup().setQuery(null);flush(s);Map<String,Object> finalCleanup=EmptyBoundaryCleanup.execute(s,r,null,Set.of());ck(((Number)finalCleanup.get("removed_count")).intValue()==3,"released test boundaries not removed");ck(((Number)EmptyBoundaryCleanup.execute(s,r,null,Set.of()).get("removed_count")).intValue()==0,"cleanup is not idempotent");
  SimulationActions actions=new SimulationActions(s);actions.refresh();Map<String,Object> action=new LinkedHashMap<>();action.put("type","cleanup_empty_boundaries");action.put("id",r.getObjectKeyAsString());action.put("expected_state",actions.expectedState(r.getObjectKeyAsString()));action.put("reason","清理无用空边界");
  try{actions.validate(action,"检查边界，不修改");throw new AssertionError("read-only request authorized deletion");}catch(java.io.IOException expected){checks++;}
  for(String denied:List.of("不要清理空边界，只检查","Do not remove empty boundaries"))try{actions.validate(action,denied);throw new AssertionError("explicit prohibition authorized deletion");}catch(java.io.IOException expected){checks++;}
  actions.validate(action,"清理当前区域的空边界，不求解");Map<String,Object> actionReceipt=actions.execute(action);ck(((Number)actionReceipt.get("removed_count")).intValue()==1,"typed cleanup did not remove static display-referenced empty boundary");
  ck(display.getInputParts().getObjects().equals(List.of(live))||new HashSet<>(display.getInputParts().getObjects()).equals(Set.of(live)),"cleanup changed other display selections");ck(((List<?>)actionReceipt.get("reference_updates")).size()==1,"static display update receipt missing");
  ck(s.getSimulationIterator().getCurrentIteration()==0&&((FvRepresentation)s.getRepresentationManager().getObject("Volume Mesh")).getCellCount()==cells,"cleanup changed mesh or solver iteration");ck(mesh.isDirty()==beforeCleanupDirty,"cleanup changed mesh update state");
  s.saveState(dir.resolve("fixture.sim").toString());Files.writeString(dir.resolve("result.txt"),"PASS "+checks+" native checks, "+(full?"full":"half")+", cells="+cells+", iteration=0\n");
 }
}
