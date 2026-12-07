package com.visionguard.backend.knowledge;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import com.visionguard.backend.service.ProviderDiagnostics;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/** Reuses existing credentials/base URL with independent deadlines for embeddings and grounding. */
@Component
public class RagOpenRouterClient {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(RagOpenRouterClient.class);
    public static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
    private final RestClient client;
    private final Duration readTimeout;
    private final RestClient groundingClient;
    private final Duration groundingTimeout;
    @org.springframework.beans.factory.annotation.Autowired
    public RagOpenRouterClient(@Qualifier("openRouterRestClient") RestClient shared,RagSettings settings) {
        this(bounded(shared,settings.providerTimeout()),bounded(shared,settings.groundingTimeout()),settings);
    }
    private static RestClient bounded(RestClient shared,Duration timeout) {
        var factory=new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(timeout);
        return shared.mutate().requestFactory(factory).build();
    }
    RagOpenRouterClient(RestClient embeddings,RestClient grounding,RagSettings settings) {
        client=embeddings; groundingClient=grounding; readTimeout=settings.providerTimeout(); groundingTimeout=settings.groundingTimeout();
    }
    RagOpenRouterClient(RestClient mocked) { client=mocked; groundingClient=mocked; readTimeout=Duration.ofSeconds(15); groundingTimeout=Duration.ofSeconds(35); }
    public JsonNode embeddings(Map<String,Object> payload) { return request("/embeddings",payload, 2*1024*1024); }
    public String completion(Map<String,Object> payload) {
        var root=request("/chat/completions",payload,32768);
        var choice=root.path("choices").path(0); var content=choice.path("message").path("content");
        if ("length".equals(choice.path("finish_reason").asString()))
            throw KnowledgeErrors.error(502,"RAG_PROVIDER_TRUNCATED",
                    "El proveedor alcanzó el límite de tokens al seleccionar evidencia documental. No se publicaron citas incompletas. Revisa el modelo o el límite de salida.");
        if (choice.hasNonNull("error")) throw invalid("GROUNDING_CHOICE_ERROR");
        if (!"stop".equals(choice.path("finish_reason").asString())) throw invalid("GROUNDING_FINISH_REASON");
        if (choice.path("message").hasNonNull("refusal")) throw invalid("GROUNDING_REFUSAL");
        if (!content.isString()) throw invalid("GROUNDING_CONTENT_TYPE");
        if (content.asString().isBlank()) throw invalid("GROUNDING_CONTENT_EMPTY");
        return content.asString();
    }
    private JsonNode request(String endpoint,Map<String,Object> payload,int limit) {
        long started=System.nanoTime();
        String stage=endpoint.equals("/embeddings")?"embeddings":"grounding";
        Duration timeout=stage.equals("grounding")?groundingTimeout:readTimeout;
        String outcome="FAILED";
        // Model IDs are configuration metadata, never log arbitrary payload values or provider text.
        String requestedModel=payload.get("model") instanceof String model && model.matches("[A-Za-z0-9][A-Za-z0-9_./:-]{0,199}")?model:"unavailable";
        try {
            var result=(stage.equals("grounding")?groundingClient:client).post().uri(endpoint).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .accept(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(JSON.writeValueAsString(payload)).exchange((request,response)-> {
                        int status=response.getStatusCode().value();
                        if (status<200 || status>=300) {
                            JsonNode error=null;
                            // Error bodies are untrusted and may contain private input. Read only a bounded code.
                            try {
                                byte[] bytes=response.getBody().readNBytes(8193);
                                if (bytes.length>0 && bytes.length<=8192) error=JSON.readTree(bytes);
                            } catch (java.io.IOException | tools.jackson.core.JacksonException ignored) { }
                            throw providerError(endpoint,status,error);
                        }
                        var type=response.getHeaders().getContentType();
                        if (type!=null && org.springframework.http.MediaType.TEXT_EVENT_STREAM.isCompatibleWith(type))
                            throw invalidHttp(endpoint,status,"UNEXPECTED_STREAM");
                        byte[] bytes=response.getBody().readNBytes(limit+1);
                        if (bytes.length==0 || bytes.length>limit) throw invalidHttp(endpoint,status,"BODY_SIZE_INVALID");
                        JsonNode root;
                        try { root=JSON.readTree(bytes); }
                        catch (tools.jackson.core.JacksonException ex) { throw invalidHttp(endpoint,status,"JSON_INVALID"); }
                        if (root==null || !root.isObject()) throw invalidHttp(endpoint,status,"JSON_OBJECT_REQUIRED");
                        ProviderDiagnostics.response(LOG,stage,status,root,
                                payload.get("max_tokens") instanceof Integer tokens?tokens:0,started);
                        if (root.hasNonNull("error")) throw providerError(endpoint,status,root);
                        LOG.debug("RAG_PROVIDER_RESPONSE endpoint={} httpStatus={}",endpoint,status);
                        return root;
                    });
            outcome="RESPONSE_RECEIVED";
            return result;
        } catch (ResourceAccessException ex) {
            boolean timedOut=ProviderDiagnostics.isTimeout(ex,started,timeout);
            outcome=timedOut?"TIMEOUT":"TRANSPORT";
            ProviderDiagnostics.failure(LOG,stage,outcome,started);
            if (!timedOut) throw KnowledgeErrors.error(503,"RAG_PROVIDER_UNAVAILABLE","No se pudo conectar con el proveedor de RAG.");
            throw KnowledgeErrors.error(504,"RAG_PROVIDER_TIMEOUT","No se pudo obtener una respuesta de RAG dentro del tiempo permitido.");
        } catch (RestClientException ex) {
            outcome="TRANSPORT";
            ProviderDiagnostics.failure(LOG,stage,"TRANSPORT",started);
            throw KnowledgeErrors.error(503,"RAG_PROVIDER_UNAVAILABLE","No se pudo conectar con el proveedor de RAG.");
        }
        catch (tools.jackson.core.JacksonException ex) { throw invalid("REQUEST_JSON_INVALID"); }
        catch (com.visionguard.backend.service.InspectionException ex) { outcome=ex.code(); throw ex; }
        finally {
            LOG.info("RAG_CALL_END queryId={} stage={} requestedModel={} timeoutMs={} elapsedMs={} outcome={}",
                    org.slf4j.MDC.get(ProviderDiagnostics.QUERY_ID),stage,requestedModel,timeout.toMillis(),
                    ProviderDiagnostics.elapsedMillis(started),outcome);
        }
    }
    private static com.visionguard.backend.service.InspectionException providerError(String endpoint,int status,JsonNode root) {
        String code=safeProviderCode(root);
        LOG.warn("RAG_PROVIDER_ERROR endpoint={} httpStatus={} providerCode={} queryId={}",endpoint,status,code,
                org.slf4j.MDC.get(ProviderDiagnostics.QUERY_ID));
        int effective=status>=200 && status<300 && code.matches("[45][0-9]{2}")?Integer.parseInt(code):status;
        return KnowledgeErrors.error(effective==429?429:effective==408||effective==504?504:503,
                "RAG_PROVIDER_UNAVAILABLE","El proveedor de RAG no está disponible para el modelo configurado. Revisa la configuración o reintenta más tarde.");
    }
    private static String safeProviderCode(JsonNode root) {
        if (root==null) return "unavailable";
        var code=root.path("error").path("code");
        // Allow documented HTTP codes and known symbolic codes only; never echo arbitrary provider strings.
        if ((code.isIntegralNumber() || code.isString()) && code.asString().matches("[45][0-9]{2}")) return code.asString();
        if (code.isString() && java.util.Set.of("invalid_api_key","insufficient_quota","rate_limit_exceeded",
                "model_not_found","invalid_request_error","context_length_exceeded","server_error").contains(code.asString()))
            return code.asString();
        return code.isMissingNode() || code.isNull()?"unavailable":"redacted";
    }
    private static com.visionguard.backend.service.InspectionException invalidHttp(String endpoint,int status,String reason) {
        LOG.warn("RAG_PROVIDER_INVALID_RESPONSE endpoint={} httpStatus={} reason={} queryId={}",endpoint,status,reason,
                org.slf4j.MDC.get(ProviderDiagnostics.QUERY_ID));
        return invalid();
    }
    static com.visionguard.backend.service.InspectionException invalid(String reason) {
        LOG.warn("RAG_INVALID_RESPONSE reason={} queryId={}",reason,org.slf4j.MDC.get(ProviderDiagnostics.QUERY_ID));
        return invalid();
    }
    public static com.visionguard.backend.service.InspectionException invalid() {
        return KnowledgeErrors.error(502,"RAG_INVALID_RESPONSE","El proveedor de RAG devolvió una respuesta inválida o sin evidencia verificable.");
    }
}
