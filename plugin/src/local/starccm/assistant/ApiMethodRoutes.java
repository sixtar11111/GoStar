package local.starccm.assistant;

import java.io.IOException;
import java.lang.reflect.*;
import java.util.*;
import star.base.neo.ClientServerObject;
import star.base.neo.ClientServerObjectManager;

/** Search installed method types, without traversing or initializing a live SIM object tree. */
final class ApiMethodRoutes {
    private record PathType(Class<?> type,List<String> path,Set<Class<?>> visited) {}
    static List<Map<String,Object>> routes(Class<?> root,String rootId,Class<?> wanted,String member) throws IOException {
        boolean create=member.isEmpty();
        List<PathType> level=List.of(new PathType(root,List.of(),Set.of(root)));
        for(int depth=0;depth<=5&&!level.isEmpty();depth++){
            var next=new ArrayList<PathType>();var matches=new ArrayList<Map<String,Object>>();
            for(var node:level){
                Method[] methods;
                try{methods=node.type.getMethods();}catch(LinkageError unavailable){continue;}
                Arrays.sort(methods,Comparator.comparing(NativeApiBridge::signature));
                for(var m:methods){
                    if(m.isBridge()||m.isSynthetic())continue;
                    if(create && NativeApiBridge.managedFactory(m)){
                        boolean typed=m.getParameterCount()==1;
                        if(NativeApiBridge.ownsCreatedType(m,wanted) && (typed?m.getReturnType().isAssignableFrom(wanted):m.getReturnType().equals(wanted))){
                            var bind=new LinkedHashMap<String,Object>();
                            bind.put("scope","api_bind");bind.put("query",rootId);bind.put("path",node.path);
                            bind.put("method",NativeApiBridge.signature(m));bind.put("arguments",typed?List.of(wanted.getName()):List.of());
                            if(!matches.contains(bind))matches.add(bind);
                        }
                    }else if(!create && wanted.isAssignableFrom(node.type)
                            && (NativeApiBridge.signature(m).equals(member)||m.getName().equals(member))){
                        var bind=Map.<String,Object>of("scope","api_bind","query",rootId,"path",node.path,"method",NativeApiBridge.signature(m));
                        if(!matches.contains(bind))matches.add(bind);
                    }
                    Class<?> child=m.getReturnType();
                    // Managers may expose child collections, which always require explicit object selection.
                    // Follow singleton configuration receivers only; do not guess a part or region by position.
                    if(depth==5||m.getParameterCount()!=0||m.getName().startsWith("getParent")||m.getName().startsWith("getOwner")||!ClientServerObject.class.isAssignableFrom(child)
                            ||node.visited.contains(child)||!NativeApiBridge.allowRead(m))continue;
                    boolean manager=ClientServerObjectManager.class.isAssignableFrom(child)||child.getSimpleName().endsWith("Manager");
                    boolean related=false;
                    for(Class<?> c=wanted;c!=null&&c.getName().startsWith("star.")&&c!=ClientServerObject.class;c=c.getSuperclass()){
                        if(c!=star.base.neo.NamedObject.class && c!=star.common.SimulationObject.class
                            && c.isAssignableFrom(child)){related=true;break;}
                    }
                    if(!manager&&!related)continue;
                    var path=new ArrayList<>(node.path);path.add(NativeApiBridge.signature(m));
                    var visited=new HashSet<>(node.visited);visited.add(child);
                    if(next.size()<600)next.add(new PathType(child,path,visited));
                }
            }
            if(!matches.isEmpty())return matches.stream().limit(16).toList();
            level=next;
        }
        return List.of();
    }
}
