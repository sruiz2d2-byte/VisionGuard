package com.visionguard.backend.notification;

import com.visionguard.backend.dto.DefectDto;
import com.visionguard.backend.dto.InspectionDetail;
import com.visionguard.backend.dto.InspectionReport;
import com.visionguard.backend.report.ReportSettings;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.stream.Collectors;

import static com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus.*;
import static com.visionguard.backend.dto.AnalysisResult.Severity.*;
import static com.visionguard.backend.notification.NotificationOutbox.Failure;

@Service
@ConditionalOnProperty(name = "visionguard.alerts.enabled", havingValue = "true")
public class NotificationMailService {
    private final JavaMailSender sender;
    private final AlertProperties settings;
    private final ReportSettings reportSettings;

    public NotificationMailService(JavaMailSender sender, AlertProperties settings, ReportSettings reportSettings) {
        this.sender = sender;
        this.settings = settings;
        this.reportSettings = reportSettings;
    }

    public MimeMessage prepare(InspectionDetail inspection, InspectionReport report, NotificationClaim claim)
            throws MessagingException, UnsupportedEncodingException {
        return prepare(inspection, report, claim, null);
    }

    public MimeMessage prepare(InspectionDetail inspection, InspectionReport report, NotificationClaim claim, Integer timeoutSeconds)
            throws MessagingException, UnsupportedEncodingException {
        if (report == null || report.bytes() == null || report.bytes().length == 0) {
            throw new IllegalArgumentException("Reporte vacío.");
        }
        var message = sender.createMimeMessage();
        var helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_MIXED, "UTF-8");
        helper.setFrom(settings.from(), settings.senderName());
        helper.setTo(claim.recipient());
        String title = inspection.preliminaryStatus() == DEFECTS_DETECTED ? "Defectos detectados"
                : inspection.preliminaryStatus() == NOT_EVALUABLE ? "Inspección no evaluable" : "Gravedad desconocida";
        var safeSubjectBox = inspection.boxId().replaceAll("[\\p{Cntrl}]", " ");
        helper.setSubject("[VisionGuard] " + title + " — " + inspection.productType().label() + " — " + safeSubjectBox);
        var url = settings.frontendBaseUrl().replaceAll("/+$", "") + "/inspecciones/" + inspection.inspectionId();
        var date = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss XXX '['VV']'")
                .format(inspection.analyzedAt().atZone(reportSettings.zone()));
        String status = switch (inspection.preliminaryStatus()) {
            case DEFECTS_DETECTED -> "Defectos detectados";
            case NOT_EVALUABLE -> "No evaluable";
            case NO_VISIBLE_DEFECTS -> "Sin defectos visibles";
        };
        String severity = switch (inspection.estimatedSeverity()) {
            case NONE -> "Sin gravedad";
            case LOW -> "Baja";
            case MEDIUM -> "Media";
            case HIGH -> "Alta";
            case UNKNOWN -> "Desconocida";
        };
        var types = inspection.defects().stream().map(DefectDto::type).distinct().map(type -> switch (type) {
            case DENT -> "Abolladura";
            case TEAR -> "Rotura";
            case DEFORMATION -> "Deformación";
            case OPEN_PACKAGING -> "Embalaje abierto";
            case LABEL_ISSUE -> "Problema de etiqueta";
            case INSULATION_DAMAGE -> "Aislamiento dañado";
            case EXPOSED_WIRES -> "Conductores expuestos";
            case CONNECTOR_DAMAGE -> "Conector dañado";
            case STRAIN_RELIEF_DAMAGE -> "Unión cable-conector dañada";
            case VISIBLE_CORROSION -> "Corrosión visible";
            case CABLE_CUT -> "Cable cortado";
        }).collect(Collectors.joining(", "));
        if (types.isEmpty()) types = "Ninguno registrado";
        var notice = inspection.preliminaryStatus() == NOT_EVALUABLE
                ? "La imagen no permitió una evaluación preliminar. Se requiere revisión humana."
                : inspection.preliminaryStatus() == DEFECTS_DETECTED
                ? "Se identificaron posibles defectos visibles. Se requiere revisión humana para confirmar los hallazgos."
                : "No se registraron defectos visibles, pero la gravedad no pudo determinarse. Se requiere revisión humana.";
        if (inspection.estimatedSeverity() == UNKNOWN) notice += " La gravedad general es desconocida.";
        var duration = timeoutSeconds == null ? null : switch (timeoutSeconds) {
            case 60 -> "1 minuto";
            case 300 -> "5 minutos";
            case 1800 -> "30 minutos";
            case 3600 -> "1 hora";
            case 86400 -> "24 horas";
            case 259200 -> "3 días";
            default -> throw new IllegalArgumentException("Plazo no permitido.");
        };
        var responseNotice = "El plazo comienza cuando el servidor de correo acepta esta notificación. "
                + "Si no se registra una decisión dentro del plazo, la inspección será rechazada automáticamente. "
                + "Consulta la inspección para registrar tu decisión.";
        var responsePlain = duration == null ? "" : "\n\nTiempo máximo de respuesta: " + duration + ".\n" + responseNotice;
        var responseHtml = duration == null ? "" : "<div style=\"padding:16px;border:1px solid #2563EB;margin:20px 0\">"
                + "<p><strong>Tiempo máximo de respuesta: " + escape(duration) + ".</strong></p><p>" + escape(responseNotice) + "</p></div>";
        var plain = "VisionGuard\n" + title + "\n\n" + notice + "\n\n"
                + "Producto: " + inspection.productType().label() + "\nIdentificador: " + inspection.boxId() + "\nFecha y hora: " + date + "\nEstado preliminar: " + status
                + "\nGravedad general: " + severity + "\nTotal de defectos: " + inspection.defects().size()
                + "\nTipos de defectos: " + types + "\n\nDescripción general:\n" + inspection.description()
                + responsePlain + "\n\nVer inspección: " + url + "\nReporte PDF adjunto.\n\nEvaluación preliminar asistida por IA"
                + "\nNotificación automática. Esta evaluación no constituye una decisión definitiva.";
        String accent = inspection.preliminaryStatus() == DEFECTS_DETECTED && inspection.estimatedSeverity() == HIGH
                ? "#B91C1C" : inspection.preliminaryStatus() == NOT_EVALUABLE || inspection.estimatedSeverity() == UNKNOWN
                ? "#B45309" : "#2563EB";
        var html = """
                <!doctype html><html lang="es"><head><meta charset="UTF-8"></head>
                <body style="margin:0;background:#FFFFFF;color:#0F172A;font-family:Arial,Helvetica,sans-serif">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0"><tr><td align="center">
                <table role="presentation" width="600" cellpadding="24" cellspacing="0" style="width:100%%;max-width:600px">
                <tr><td style="background:#0F172A;color:#FFFFFF;font-size:26px;font-weight:bold">VisionGuard</td></tr>
                <tr><td><h1 style="font-size:22px;color:%s">%s</h1><p style="line-height:1.6">%s</p>
                <table width="100%%" cellpadding="8" cellspacing="0" style="border:1px solid #CBD5E1;border-collapse:collapse">%s</table>
                <h2 style="font-size:17px">Descripción general</h2><p style="line-height:1.6;white-space:pre-wrap">%s</p>
                %s
                <p style="margin:28px 0"><a href="%s" style="background:#2563EB;color:#FFFFFF;padding:14px 22px;text-decoration:none;border-radius:6px;display:inline-block">Ver inspección</a></p>
                <p>Reporte PDF adjunto.</p></td></tr>
                <tr><td style="border-top:1px solid #CBD5E1;color:#475569;font-size:12px;line-height:1.6">
                Evaluación preliminar asistida por IA<br>Notificación automática. Esta evaluación no constituye una decisión definitiva.
                </td></tr></table></td></tr></table></body></html>
                """.formatted(accent, escape(title), escape(notice),
                row("Producto", inspection.productType().label()) + row("Identificador", inspection.boxId()) + row("Fecha y hora", date) + row("Estado preliminar", status)
                        + row("Gravedad general", severity) + row("Total de defectos", Integer.toString(inspection.defects().size()))
                        + row("Tipos de defectos", types), escape(inspection.description()), responseHtml, escape(url));
        helper.setText(plain, html);
        helper.addAttachment(report.filename(), new ByteArrayResource(report.bytes()), "application/pdf");
        message.setHeader("Auto-Submitted", "auto-generated");
        return message;
    }

    @Transactional(propagation = Propagation.NEVER)
    public void send(MimeMessage message) { sender.send(message); }

    public Failure classifySmtpFailure(RuntimeException failure) {
        if (failure instanceof MailAuthenticationException) return Failure.SMTP_AUTH_FAILED;
        // Solo errores inequívocos de establecimiento de conexión permiten reintentos.
        // Timeout, desconexión, rechazo DATA y cualquier otro resultado se tratan conservadoramente.
        if (failure instanceof MailSendException) {
            var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
            boolean connectionFailure = false;
            for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
                if (cause instanceof SendFailedException) return Failure.SMTP_UNCERTAIN;
                if (cause instanceof ConnectException || cause instanceof UnknownHostException) connectionFailure = true;
            }
            if (connectionFailure) return Failure.SMTP_CONNECT_FAILED;
        }
        return Failure.SMTP_UNCERTAIN;
    }

    private static String row(String label, String value) {
        return "<tr><th align=\"left\" style=\"border-bottom:1px solid #E2E8F0\">" + escape(label)
                + "</th><td style=\"border-bottom:1px solid #E2E8F0\">" + escape(value) + "</td></tr>";
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
