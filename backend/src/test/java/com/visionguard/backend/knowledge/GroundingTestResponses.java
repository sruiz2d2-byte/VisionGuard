package com.visionguard.backend.knowledge;
import java.util.*;
public final class GroundingTestResponses {
    public static String response(Map<String,Object> payload,UUID... ids) {
        var messages=(List<?>)payload.get("messages");
        if (messages==null) return null; // Mockito invokes the previous answer while replacing a stub.
        boolean audit=((Map<?,?>)messages.get(0)).get("content").toString().contains("AUDITORIA_DE_RESPALDO");
        return RagOpenRouterClient.JSON.writeValueAsString(audit
                ?Map.of("sufficient",true,"assessments",Arrays.stream(ids).map(id->Map.of("chunkId",id,"relevant",true,"directSupport",true,"completeContext",true)).toList())
                :Map.of("insufficient",false,"chunkIds",List.of(ids)));
    }
}
