import { productLabels } from '../utils/products'
import { Box, Clock3, Cpu, MapPin, ScanLine, ShieldCheck } from 'lucide-react'
import type { InspectionDetail, InspectionResponse } from '../types/inspection'
import { formatDate, localTimezone } from '../utils/format'
import { defectLabels } from '../utils/labels'
import { AiNotice, EmptyState } from './Feedback'
import { SeverityBadge, StatusBadge } from './Badges'
import { InspectionImage } from './InspectionImage'
import { ReportDownloadButton } from './ReportDownloadButton'
import type { ReactNode } from 'react'

export function InspectionResults({
  inspection,
  afterSummary,
}: {
  inspection: InspectionResponse | InspectionDetail
  afterSummary?: ReactNode
}) {
  return (
    <div className="results-stack">
      <AiNotice />
      <div className="result-actions">
        <ReportDownloadButton
          id={inspection.inspectionId}
          boxId={inspection.boxId}
        />
      </div>
      <section
        className="panel result-summary"
        aria-label="Resumen de inspección"
      >
        <div className="result-identity">
          <div className="icon-tile">
            <Box size={23} />
          </div>
          <div>
            <p className="eyebrow">
              {productLabels[inspection.productType ?? 'BOX']} · Identificador
            </p>
            <h2>{inspection.boxId}</h2>
          </div>
        </div>
        <div className="result-badges">
          <div>
            <span className="meta-label">Estado preliminar</span>
            <StatusBadge value={inspection.preliminaryStatus} />
          </div>
          <div>
            <span className="meta-label">Gravedad global</span>
            <SeverityBadge value={inspection.estimatedSeverity} />
          </div>
        </div>
        <dl className="metadata">
          <div>
            <dt>
              <ScanLine size={16} />
              UUID de inspección
            </dt>
            <dd className="uuid">{inspection.inspectionId}</dd>
          </div>
          <div>
            <dt>
              <Clock3 size={16} />
              Fecha y hora local
            </dt>
            <dd>
              {formatDate(inspection.analyzedAt)}
              <span className="timezone">{localTimezone}</span>
            </dd>
          </div>
          {'aiModel' in inspection && (
            <div>
              <dt>
                <Cpu size={16} />
                Modelo de IA utilizado
              </dt>
              <dd>{inspection.aiModel || 'No registrado'}</dd>
            </div>
          )}
        </dl>
      </section>
      {afterSummary}
      <div className="inspection-columns">
        <section className="panel photo-panel">
          <div className="panel-heading">
            <h2>Fotografía original</h2>
            <span className="subtle">Sin anotaciones</span>
          </div>
          <InspectionImage
            key={inspection.inspectionId}
            id={inspection.inspectionId}
            available={Boolean(inspection.imagePath?.trim())}
            boxId={inspection.boxId}
          />
          <p className="photo-note">
            Las ubicaciones son aproximaciones textuales proporcionadas por la
            IA.
          </p>
        </section>
        <div className="results-stack">
          <section className="panel">
            <div className="panel-heading">
              <h2>Evaluación general</h2>
            </div>
            <p className="result-description">{inspection.description}</p>
          </section>
          <section className="panel">
            <div className="panel-heading">
              <h2>Recomendaciones</h2>
              <ShieldCheck size={18} className="text-blue" />
            </div>
            <ul className="recommendations">
              {inspection.recommendations.map((text, index) => (
                <li key={index}>{text}</li>
              ))}
            </ul>
          </section>
        </div>
      </div>
      <section className="panel">
        <div className="panel-heading">
          <h2>
            Defectos detectados{' '}
            <span className="count-pill">{inspection.defects.length}</span>
          </h2>
          <span className="subtle">Evaluación visual preliminar</span>
        </div>
        {inspection.defects.length === 0 ? (
          <EmptyState
            compact
            title={
              inspection.preliminaryStatus === 'NOT_EVALUABLE'
                ? 'No se pudo evaluar el producto'
                : 'No se registraron defectos'
            }
          >
            Consulta la evaluación general y las recomendaciones.
          </EmptyState>
        ) : (
          <div className="defect-list">
            {inspection.defects.map((defect, index) => (
              <article className="defect-item" key={index}>
                <div className="defect-heading">
                  <h3>{defectLabels[defect.type]}</h3>
                  <span className="severity-caption">
                    Gravedad <SeverityBadge value={defect.estimatedSeverity} />
                  </span>
                </div>
                <p className="defect-location">
                  <MapPin size={16} aria-hidden="true" />
                  {defect.approximateLocation}
                </p>
                <p>{defect.description}</p>
              </article>
            ))}
          </div>
        )}
      </section>
    </div>
  )
}
