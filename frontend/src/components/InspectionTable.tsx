import { Eye } from 'lucide-react'
import { Link } from 'react-router-dom'
import type { InspectionSummary } from '../types/inspection'
import { formatDate } from '../utils/format'
import { StatusBadge, SeverityBadge } from './Badges'
import { InspectionImage } from './InspectionImage'

export function InspectionTable({
  inspections,
}: {
  inspections: InspectionSummary[]
}) {
  return (
    <div
      className="table-scroll"
      role="region"
      aria-label="Tabla de inspecciones"
      tabIndex={0}
    >
      <table>
        <thead>
          <tr>
            <th scope="col">Caja</th>
            <th scope="col">Fecha y hora local</th>
            <th scope="col">Estado preliminar</th>
            <th scope="col">Gravedad</th>
            <th scope="col">
              <span className="sr-only">Acciones</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {inspections.map((item) => (
            <tr key={item.inspectionId}>
              <td>
                <div className="box-cell">
                  <InspectionImage
                    key={item.inspectionId}
                    id={item.inspectionId}
                    available={Boolean(item.imagePath?.trim())}
                    boxId={item.boxId}
                    thumbnail
                  />
                  <div>
                    <Link
                      className="box-link"
                      to={`/inspecciones/${item.inspectionId}`}
                    >
                      {item.boxId}
                    </Link>
                    <span className="table-id" title={item.inspectionId}>
                      {item.inspectionId.slice(0, 8)}
                    </span>
                  </div>
                </div>
              </td>
              <td className="date-cell">{formatDate(item.analyzedAt)}</td>
              <td>
                <StatusBadge value={item.preliminaryStatus} />
              </td>
              <td>
                <SeverityBadge value={item.estimatedSeverity} />
              </td>
              <td>
                <Link
                  className="detail-link"
                  to={`/inspecciones/${item.inspectionId}`}
                  aria-label={`Ver inspección de ${item.boxId}, ${item.inspectionId}`}
                >
                  <Eye size={17} />
                  Ver detalle
                </Link>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
