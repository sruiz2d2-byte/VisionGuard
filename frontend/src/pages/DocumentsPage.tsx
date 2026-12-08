import { useCallback, useEffect, useRef, useState } from 'react'
import { FileText, LoaderCircle, RefreshCw, Upload, Trash2 } from 'lucide-react'
import { PageHeading } from '../components/PageHeading'
import { useApiQuery } from '../hooks/useApiQuery'
import { knowledgeApi } from '../services/knowledgeApi'
import { formatDate } from '../utils/format'
import type { DocumentProduct, QualityDocument } from '../types/knowledge'
import './documents.css'

const labels = {
  PROCESSING: 'Procesando',
  READY: 'Disponible',
  FAILED: 'Error de indexación',
  DELETING: 'Eliminación pendiente',
}
const errors: Record<string, string> = {
  RAG_PROVIDER_UNAVAILABLE:
    'El modelo de embeddings no estuvo disponible. Revisa la configuración o reintenta.',
  RAG_PROVIDER_TIMEOUT:
    'El proveedor no respondió a tiempo. Puedes reintentar.',
  DOCUMENT_STORAGE_ERROR:
    'No se pudo completar la operación en Storage. Revisa el bucket y sus permisos.',
  DOCUMENT_STORAGE_TIMEOUT:
    'Storage no respondió a tiempo. Puedes reintentar la operación.',
  DOCUMENT_PROCESSING_TIMEOUT:
    'Se alcanzó el límite de procesamiento. Prueba con un PDF más pequeño.',
  DOCUMENT_ORIGINAL_MISSING:
    'El PDF original ya no está disponible. Elimina este registro y vuelve a cargarlo.',
}
export function DocumentsPage() {
  const [productType, setProductType] = useState<DocumentProduct>('BOX')
  const [page, setPage] = useState(0)
  const capabilities = useApiQuery(
    useCallback((signal: AbortSignal) => knowledgeApi.capabilities(signal), []),
  )
  const query = useCallback(
    (signal: AbortSignal) => knowledgeApi.list(page, signal),
    [page],
  )
  const documents = useApiQuery(capabilities.data?.enabled ? query : null)
  const [file, setFile] = useState<File | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [confirm, setConfirm] = useState<QualityDocument | null>(null)
  const active = useRef<AbortController | null>(null)
  const timer = useRef<number | null>(null)
  const input = useRef<HTMLInputElement>(null)
  useEffect(
    () => () => {
      active.current?.abort()
      active.current = null
      if (timer.current !== null) window.clearTimeout(timer.current)
    },
    [],
  )
  function select(selected: File | undefined) {
    setError(null)
    setNotice(null)
    setFile(null)
    if (!selected) return
    if (
      !selected.name.toLowerCase().endsWith('.pdf') ||
      (selected.type && selected.type !== 'application/pdf')
    ) {
      setError('Selecciona únicamente un archivo PDF.')
      return
    }
    if (
      !selected.size ||
      selected.size > (capabilities.data?.maxDocumentSize ?? 5 * 1024 * 1024)
    ) {
      setError('El PDF está vacío o supera el tamaño máximo permitido.')
      return
    }
    setFile(selected)
  }
  async function run(
    action: (signal: AbortSignal) => Promise<unknown>,
    success: string,
  ) {
    if (active.current) return
    const controller = new AbortController()
    active.current = controller
    setBusy(true)
    setError(null)
    setNotice(null)
    const timeout = window.setTimeout(() => controller.abort(), 180000)
    timer.current = timeout
    try {
      await action(controller.signal)
      if (active.current !== controller) return
      setNotice(success)
      setConfirm(null)
      setFile(null)
      if (input.current) input.current.value = ''
      documents.retry()
    } catch (cause) {
      if (active.current === controller) {
        setError(
          `${controller.signal.aborted ? 'La operación tardó demasiado.' : cause instanceof Error ? cause.message : 'No se pudo completar la operación.'} Actualiza la lista antes de reintentar: el servidor puede haber terminado el procesamiento.`,
        )
        documents.retry()
      }
    } finally {
      window.clearTimeout(timeout)
      if (active.current === controller) {
        active.current = null
        timer.current = null
        setBusy(false)
      }
    }
  }
  const enabled = capabilities.data?.enabled === true
  return (
    <div className="documents-page">
      <PageHeading
        eyebrow="VISIONGUARD"
        title="Manuales de calidad"
        description="Carga documentos PDF privados para consultar sus criterios desde el Asistente IA."
        action={
          <button
            className="button secondary"
            disabled={busy || documents.loading || capabilities.loading}
            onClick={() => {
              capabilities.retry()
              documents.retry()
            }}
          >
            <RefreshCw size={16} />
            Actualizar
          </button>
        }
      />
      {capabilities.loading && (
        <p role="status">Consultando disponibilidad documental…</p>
      )}
      {capabilities.error && <p role="alert">{capabilities.error}</p>}
      {capabilities.data && !enabled && (
        <section className="panel documents-disabled">
          <FileText size={24} />
          <h2>RAG todavía no está habilitado</h2>
          <p>
            La gestión de manuales estará disponible cuando se complete su
            configuración. Las consultas de inspecciones siguen disponibles en
            el asistente.
          </p>
        </section>
      )}
      {enabled && (
        <>
          <form
            className="panel document-upload"
            onSubmit={(event) => {
              event.preventDefault()
              if (file)
                void run(
                  (signal) => knowledgeApi.upload(file, signal, productType),
                  'Documento procesado y disponible para consulta.',
                )
            }}
          >
            <div>
              <Upload size={24} />
              <h2>Subir manual PDF</h2>
              <p>
                Máximo{' '}
                {Math.round(
                  (capabilities.data?.maxDocumentSize ?? 0) / 1024 / 1024,
                )}{' '}
                MB y {capabilities.data?.maxDocumentPages} páginas. PDF con
                texto extraíble; sin OCR.
              </p>
              <p>
                El texto se enviará al proveedor de IA configurado para
                indexarlo y responder consultas. Puede generar costes.
              </p>
            </div>
            <label className="field">
              <span>Producto del manual</span>
              <select
                value={productType}
                disabled={busy}
                onChange={(event) =>
                  setProductType(event.target.value as DocumentProduct)
                }
              >
                <option value="BOX">Caja de cartón</option>
                <option value="USB_CABLE">Cable USB</option>
                <option value="GENERAL">
                  General: aplicable a ambos productos
                </option>
              </select>
            </label>
            <p>
              Usa General únicamente si el contenido aplica realmente a cajas y
              cables USB.
            </p>
            <label htmlFor="quality-pdf">Seleccionar PDF</label>
            <input
              ref={input}
              id="quality-pdf"
              type="file"
              accept=".pdf,application/pdf"
              disabled={busy}
              onChange={(event) => select(event.target.files?.[0])}
            />
            {file && (
              <p>
                {file.name} · {(file.size / 1024).toFixed(1)} KB
              </p>
            )}
            <button
              className="button primary"
              disabled={busy || !file}
              type="submit"
            >
              {busy ? (
                <LoaderCircle size={17} className="spin" />
              ) : (
                <Upload size={17} />
              )}
              Cargar e indexar
            </button>
          </form>
          {busy && (
            <p className="document-progress" role="status">
              <LoaderCircle size={18} className="spin" />
              Procesando la operación documental… Puede tardar mientras se
              extrae el texto y se generan los embeddings.
            </p>
          )}
          {error && (
            <div className="documents-feedback" role="alert">
              {error}
            </div>
          )}
          {notice && (
            <p className="documents-feedback" role="status">
              {notice}
            </p>
          )}
          {documents.loading && <p role="status">Consultando documentos…</p>}
          {documents.error && <p role="alert">{documents.error}</p>}
          {documents.data && (
            <section
              className="panel document-list"
              aria-label="Documentos de calidad"
            >
              <div className="panel-heading">
                <h2>Documentos cargados</h2>
                <span>{documents.data.totalElements} documentos</span>
              </div>
              {!documents.data.content.length && (
                <p className="document-empty">
                  {documents.data.totalElements === 0
                    ? 'Todavía no hay manuales cargados. Selecciona un PDF para empezar.'
                    : 'No hay documentos en esta página. Usa Anterior para volver al catálogo.'}
                </p>
              )}
              {documents.data.content.map((doc) => (
                <article className="document-row" key={doc.id}>
                  <FileText size={22} aria-hidden="true" />
                  <div className="document-information">
                    <h3>{doc.originalName}</h3>
                    <label className="field">
                      <span>Clasificación de {doc.originalName}</span>
                      <select
                        value={doc.productType ?? ''}
                        disabled={
                          busy ||
                          doc.status === 'PROCESSING' ||
                          doc.status === 'DELETING'
                        }
                        onChange={(event) => {
                          if (event.target.value)
                            void run(
                              (signal) =>
                                knowledgeApi.classify(
                                  doc.id,
                                  event.target.value as DocumentProduct,
                                  signal,
                                ),
                              'Clasificación actualizada.',
                            )
                        }}
                      >
                        <option value="" disabled>
                          Sin clasificación: excluido de consultas
                        </option>
                        <option value="BOX">Caja de cartón</option>
                        <option value="USB_CABLE">Cable USB</option>
                        <option value="GENERAL">
                          General: ambos productos
                        </option>
                      </select>
                    </label>
                    <p>
                      {doc.pageCount} páginas · {formatDate(doc.uploadedAt)}
                    </p>
                    <span className={`badge document-status-${doc.status}`}>
                      {labels[doc.status]}
                    </span>
                    {!doc.indexCompatible && (
                      <p>
                        Este índice usa otro modelo o dimensión. Reindexa el
                        documento para consultarlo con la configuración actual.
                      </p>
                    )}
                    {doc.errorCode && (
                      <p className="document-error">
                        {errors[doc.errorCode] ??
                          'No se completó la operación. Revisa el estado del original y reintenta.'}
                      </p>
                    )}
                  </div>
                  <div className="document-actions">
                    {doc.originalAvailable && doc.status !== 'DELETING' && (
                      <a
                        className="button secondary"
                        href={knowledgeApi.fileUrl(doc.id)}
                        target="_blank"
                        rel="noopener noreferrer"
                      >
                        Ver PDF
                      </a>
                    )}
                    {(doc.status === 'FAILED' ||
                      doc.status === 'PROCESSING' ||
                      (doc.status === 'READY' && !doc.indexCompatible)) && (
                      <button
                        className="button secondary"
                        disabled={busy}
                        onClick={() =>
                          void run(
                            (signal) => knowledgeApi.retry(doc.id, signal),
                            'Indexación completada.',
                          )
                        }
                      >
                        {doc.status === 'PROCESSING'
                          ? 'Recuperar procesamiento'
                          : doc.status === 'FAILED'
                            ? 'Reintentar'
                            : 'Reindexar'}
                      </button>
                    )}
                    <button
                      className="button ghost"
                      disabled={busy || doc.status === 'PROCESSING'}
                      onClick={() => setConfirm(doc)}
                    >
                      <Trash2 size={16} />
                      {doc.status === 'DELETING'
                        ? 'Reintentar eliminación'
                        : 'Eliminar'}
                    </button>
                  </div>
                </article>
              ))}
              <div className="document-pagination">
                <button
                  className="button secondary"
                  disabled={busy || page === 0}
                  onClick={() => setPage((p) => p - 1)}
                >
                  Anterior
                </button>
                <span>Página {page + 1}</span>
                <button
                  className="button secondary"
                  disabled={
                    busy ||
                    (page + 1) * documents.data.size >=
                      documents.data.totalElements
                  }
                  onClick={() => setPage((p) => p + 1)}
                >
                  Siguiente
                </button>
              </div>
            </section>
          )}
        </>
      )}
      {confirm && (
        <div className="documents-confirm-backdrop">
          <section
            className="panel documents-confirm"
            role="alertdialog"
            aria-modal="true"
            aria-labelledby="delete-document-title"
            aria-describedby="delete-document-description"
          >
            <h2 id="delete-document-title">Eliminar documento</h2>
            <p id="delete-document-description">
              Se eliminarán «{confirm.originalName}», su PDF privado y sus
              fragmentos. Las inspecciones no se modificarán.
            </p>
            <div>
              <button
                autoFocus
                className="button secondary"
                disabled={busy}
                onClick={() => setConfirm(null)}
              >
                Cancelar
              </button>
              <button
                className="button primary"
                disabled={busy}
                onClick={() =>
                  void run(
                    (signal) => knowledgeApi.remove(confirm.id, signal),
                    'Documento eliminado.',
                  )
                }
              >
                Confirmar eliminación
              </button>
            </div>
          </section>
        </div>
      )}
    </div>
  )
}
