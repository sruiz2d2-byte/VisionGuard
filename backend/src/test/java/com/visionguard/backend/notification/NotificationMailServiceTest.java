package com.visionguard.backend.notification;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto;
import com.visionguard.backend.dto.InspectionDetail;
import com.visionguard.backend.dto.InspectionReport;
import com.visionguard.backend.report.ReportSettings;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationMailServiceTest {
    private final JavaMailSender sender = mock(JavaMailSender.class);
    private final UUID id = UUID.randomUUID();
    private final NotificationClaim claim = new NotificationClaim(UUID.randomUUID(), id, "reviewer@visionguard.test", UUID.randomUUID(), 1);
    private NotificationMailService mail;

    @BeforeEach
    void setUp() {
        mail = new NotificationMailService(sender, NotificationTestSupport.settings(), new ReportSettings("America/Mexico_City"));
        when(sender.createMimeMessage()).thenAnswer(invocation -> new MimeMessage((Session) null));
    }

    @Test
    void buildsSpanishMultipartAlternativesEscapesHtmlAndPreservesPdfBytesAndFilename() throws Exception {
        var defect = new DefectDto(DefectDto.Type.DENT, Severity.HIGH, "Esquina", "Descripción");
        var detail = new InspectionDetail(id, "Caja <img src=x onerror=alert(1)> & \"uno\" 'dos'", Instant.parse("2026-12-04T18:00:00Z"),
                PreliminaryStatus.DEFECTS_DETECTED, List.of(defect, defect), Severity.HIGH,
                "<script>alert('x')</script> & descripción", List.of(), null, null);
        var bytes = new com.visionguard.backend.report.InspectionPdfRenderer()
                .render(detail, null, Instant.parse("2026-12-04T19:00:00Z"), java.time.ZoneId.of("America/Mexico_City"));
        var message = mail.prepare(detail, new InspectionReport(bytes, "VisionGuard_safe.pdf"), claim);
        message.saveChanges();
        assertThat(message.getSubject()).startsWith("[VisionGuard] Defectos detectados — ");
        assertThat(message.getFrom()[0].toString()).contains("VisionGuard");
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo(claim.recipient());
        assertThat(message.getHeader("Auto-Submitted")).containsExactly("auto-generated");
        var parts = flatten(message);
        var html = parts.stream().filter(part -> mime(part, "text/html")).findFirst().orElseThrow().getContent().toString();
        var text = parts.stream().filter(part -> mime(part, "text/plain")).findFirst().orElseThrow().getContent().toString();
        assertThat(html).contains("#0F172A", "#2563EB", "#B91C1C", "#FFFFFF", "Total de defectos", ">2<")
                .contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; descripción", "&quot;uno&quot;", "&#39;dos&#39;")
                .contains("href=\"http://localhost:5173/inspecciones/" + id + "\"", "Evaluación preliminar asistida por IA")
                .doesNotContain("<script>", "<img", "<link");
        assertThat(html.split("Abolladura", -1)).hasSize(2);
        assertThat(text).contains(detail.boxId(), detail.description(), "Gravedad general: Alta", "Total de defectos: 2",
                "Ver inspección: http://localhost:5173/inspecciones/" + id, "Notificación automática");
        assertThat(text).doesNotContain("Tiempo máximo de respuesta", "rechazada automáticamente");
        assertThat(html).doesNotContain("Tiempo máximo de respuesta", "rechazada automáticamente");
        var pdf = parts.stream().filter(part -> mime(part, "application/pdf")).findFirst().orElseThrow();
        assertThat(pdf.getFileName()).isEqualTo("VisionGuard_safe.pdf");
        assertThat(pdf.getInputStream().readAllBytes()).isEqualTo(bytes);
        try (var document = org.apache.pdfbox.Loader.loadPDF(pdf.getInputStream().readAllBytes())) {
            assertThat(document.getNumberOfPages()).isGreaterThan(0);
        }
        verify(sender, never()).send(any(MimeMessage.class));
    }

    @ParameterizedTest
    @CsvSource({"DEFECTS_DETECTED,UNKNOWN,Defectos detectados", "NOT_EVALUABLE,UNKNOWN,Inspección no evaluable",
            "NO_VISIBLE_DEFECTS,UNKNOWN,Gravedad desconocida"})
    void usesStatusPrecedenceAndRetainsUnknownSeverity(PreliminaryStatus status, Severity severity, String subject) throws Exception {
        var detail = new InspectionDetail(id, "CAJA-1", Instant.now(), status, List.of(), severity, "Sin detalles adicionales", List.of(), null, null);
        var message = mail.prepare(detail, new InspectionReport(new byte[]{1}, "safe.pdf"), claim);
        message.saveChanges();
        assertThat(message.getSubject()).isEqualTo("[VisionGuard] " + subject + " — Caja de cartón — CAJA-1");
        var html = flatten(message).stream().filter(part -> mime(part, "text/html")).findFirst().orElseThrow().getContent().toString();
        assertThat(html).contains("Desconocida", "La gravedad general es desconocida", "#B45309", "Ninguno registrado");
    }

    @Test
    void respectsBasePathAndRejectsEmptyAttachment() throws Exception {
        mail = new NotificationMailService(sender, NotificationTestSupport.settings(Map.of("frontend-base-url", "https://visionguard.test/app/")), new ReportSettings("UTC"));
        var detail = new InspectionDetail(id, "CAJA", Instant.now(), PreliminaryStatus.NOT_EVALUABLE, List.of(), Severity.UNKNOWN, "Descripción", List.of(), null, null);
        var message = mail.prepare(detail, new InspectionReport(new byte[]{1}, "safe.pdf"), claim);
        message.saveChanges();
        var html = flatten(message).stream().filter(part -> mime(part, "text/html")).findFirst().orElseThrow().getContent().toString();
        assertThat(html).contains("https://visionguard.test/app/inspecciones/" + id);
        assertThatThrownBy(() -> mail.prepare(detail, new InspectionReport(new byte[0], "safe.pdf"), claim)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyRetriesUnambiguousConnectionFailures() {
        assertThat(mail.classifySmtpFailure(new MailSendException("secret", new ConnectException("secret"))))
                .isEqualTo(NotificationOutbox.Failure.SMTP_CONNECT_FAILED);
        assertThat(mail.classifySmtpFailure(new MailAuthenticationException("secret")))
                .isEqualTo(NotificationOutbox.Failure.SMTP_AUTH_FAILED);
        assertThat(mail.classifySmtpFailure(new MailSendException("secret", new SocketTimeoutException("secret"))))
                .isEqualTo(NotificationOutbox.Failure.SMTP_UNCERTAIN);
        assertThat(mail.classifySmtpFailure(new MailSendException("secret")))
                .isEqualTo(NotificationOutbox.Failure.SMTP_UNCERTAIN);
    }

    @ParameterizedTest
    @CsvSource({"60,1 minuto", "300,5 minutos", "1800,30 minutos", "3600,1 hora", "86400,24 horas", "259200,3 días"})
    void includesCapturedTimeoutInBothAlternativesWithoutInventingADeadline(int timeout, String label) throws Exception {
        var detail = new InspectionDetail(id, "CAJA", Instant.parse("2026-12-04T18:00:00Z"), PreliminaryStatus.NOT_EVALUABLE,
                List.of(), Severity.UNKNOWN, "Descripción original", List.of(), null, null);
        var bytes = new byte[]{1, 2, 3};
        var message = mail.prepare(detail, new InspectionReport(bytes, "original.pdf"), claim, timeout);
        message.saveChanges();
        var parts = flatten(message);
        for (var type : List.of("text/plain", "text/html")) {
            var body = parts.stream().filter(part -> mime(part, type)).findFirst().orElseThrow().getContent().toString();
            assertThat(body).contains("Tiempo máximo de respuesta: " + label, "El plazo comienza cuando el servidor de correo acepta esta notificación",
                    "rechazada automáticamente", "Consulta la inspección", "Ver inspección", "http://localhost:5173/inspecciones/" + id)
                    .doesNotContain("Fecha límite", "deadline_at", ">Aceptar<", ">Rechazar<");
        }
        var pdf = parts.stream().filter(part -> mime(part, "application/pdf")).findFirst().orElseThrow();
        assertThat(pdf.getFileName()).isEqualTo("original.pdf");
        assertThat(pdf.getInputStream().readAllBytes()).isEqualTo(bytes);
    }

    private static boolean mime(Part part, String type) {
        try { return part.isMimeType(type); } catch (Exception ex) { throw new AssertionError(ex); }
    }

    private static List<Part> flatten(Part part) throws Exception {
        var parts = new ArrayList<Part>();
        parts.add(part);
        if (part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) parts.addAll(flatten(multipart.getBodyPart(i)));
        }
        return parts;
    }
}
