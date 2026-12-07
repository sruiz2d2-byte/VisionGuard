package com.visionguard.backend.service;

import org.slf4j.Logger;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Set;

/** Only bounded operational metadata; never provider bodies, messages, prompts or credentials. */
public final class ProviderDiagnostics {
    private ProviderDiagnostics() { }
    public static final String QUERY_ID="assistantQueryId";
    private static final Set<String> FINISH_REASONS=Set.of("stop","length","error","content_filter","tool_calls");
    public static boolean isTimeout(Throwable failure,long started,java.time.Duration timeout) {
        for (int depth=0;failure!=null && depth<16;depth++,failure=failure.getCause())
            if (failure instanceof SocketTimeoutException || failure instanceof HttpTimeoutException) return true;
        // Spring's JDK transport can expire while reading the body by closing its InputStream.
        // That IOException need not contain HttpTimeoutException: the exhausted deadline is evidence too.
        return System.nanoTime()-started>=timeout.toNanos();
    }
    public static void response(Logger log,String stage,int status,JsonNode root,int maxTokens,long started) {
        var reason=root.path("choices").path(0).path("finish_reason");
        String finish=reason.isString() && FINISH_REASONS.contains(reason.asString())?reason.asString():"unknown";
        var id=root.path("id");
        String generation=id.isString() && id.asString().matches("gen-[A-Za-z0-9_-]{1,100}")?id.asString():"unavailable";
        var tokens=root.path("usage").path("completion_tokens");
        var model=root.path("model");
        String resolvedModel=model.isString() && model.asString().matches("[A-Za-z0-9][A-Za-z0-9_./:-]{0,199}")?model.asString():"unavailable";
        long completion=tokens.isIntegralNumber() && tokens.canConvertToLong() && tokens.asLong()>=0 && tokens.asLong()<=1000000
                ?tokens.asLong():-1;
        log.info("AI_PROVIDER_RESPONSE queryId={} stage={} httpStatus={} generationId={} finishReason={} maxTokens={} completionTokens={} elapsedMs={} resolvedModel={}",
                MDC.get(QUERY_ID),stage,status,generation,finish,maxTokens,completion,elapsedMillis(started),resolvedModel);
    }
    public static void failure(Logger log,String stage,String reason,long started) {
        log.warn("AI_PROVIDER_FAILURE queryId={} stage={} reason={} elapsedMs={}",MDC.get(QUERY_ID),stage,reason,elapsedMillis(started));
    }
    public static long elapsedMillis(long started) { return (System.nanoTime()-started)/1000000; }
}
