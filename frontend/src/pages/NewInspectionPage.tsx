import { useEffect, useRef, useState } from 'react'
import {
  Camera,
  Check,
  ImagePlus,
  LoaderCircle,
  ScanLine,
  Sun,
  Upload,
  X,
} from 'lucide-react'
import { Link } from 'react-router-dom'
import { AiNotice, ErrorState } from '../components/Feedback'
import { InspectionResults } from '../components/InspectionResults'
import { PageHeading } from '../components/PageHeading'
import { useAnalysis } from '../hooks/analysisContext'
import {
  validateBoxId,
  validateImage,
  validateImageContent,
} from '../utils/validation'

import type { ProductType } from '../types/inspection'
import { ProductSelect } from '../components/ProductSelect'
import { productDefects } from '../utils/products'
import { defectLabels } from '../utils/labels'

export function NewInspectionPage() {
  const [productType, setProductType] = useState<ProductType>('BOX')
  const [boxId, setBoxId] = useState('')
  const [file, setFile] = useState<File | null>(null)
  const [preview, setPreview] = useState<string | null>(null)
  const [fileError, setFileError] = useState<string | null>(null)
  const [boxError, setBoxError] = useState<string | null>(null)
  const [dragging, setDragging] = useState(false)
  const [validating, setValidating] = useState(false)
  const selectionVersion = useRef(0)
  const input = useRef<HTMLInputElement>(null)
  const { pending, result, error, analyze, reset } = useAnalysis()
  const disabled = pending || validating

  useEffect(() => {
    if (preview) return () => URL.revokeObjectURL(preview)
  }, [preview])
  useEffect(
    () => () => {
      selectionVersion.current += 1
    },
    [],
  )

  async function selectFiles(files: FileList | null) {
    if (pending || !files?.length) return
    const version = ++selectionVersion.current
    const selected = files[0]
    const count = files.length
    setFile(null)
    setPreview(null)
    setFileError(null)
    if (input.current) input.current.value = ''
    if (count !== 1) {
      setFileError('Selecciona una sola fotografía por inspección.')
      setValidating(false)
      return
    }
    const validationError = validateImage(selected)
    if (validationError) {
      setFileError(validationError)
      setValidating(false)
      return
    }
    setValidating(true)
    const contentError = await validateImageContent(selected)
    if (selectionVersion.current !== version) return
    setValidating(false)
    if (contentError) {
      setFileError(contentError)
      return
    }
    setFile(selected)
    setPreview(URL.createObjectURL(selected))
  }

  if (result)
    return (
      <>
        <PageHeading
          eyebrow="ANÁLISIS COMPLETADO"
          title="Resultado de inspección"
          description="La inspección se guardó y está disponible en el historial."
          action={
            <button
              className="button secondary"
              onClick={() => {
                reset()
                setFile(null)
                setPreview(null)
                setBoxId('')
              }}
            >
              Iniciar otra inspección
            </button>
          }
        />
        <div className="success-banner" role="status">
          <Check size={19} />
          <span>Inspección guardada correctamente</span>
          <Link
            className="text-link"
            to={`/inspecciones/${result.inspectionId}`}
          >
            Abrir detalle guardado
          </Link>
        </div>
        <p className="field-hint">
          Consulta la decisión de calidad y su plazo desde el detalle guardado.
        </p>
        <InspectionResults inspection={result} />
      </>
    )
  return (
    <>
      <PageHeading
        eyebrow="INSPECCIÓN VISUAL"
        title="Nueva inspección"
        description="Carga una fotografía del producto y obtén una evaluación preliminar con IA."
      />
      <AiNotice />
      <div className="upload-columns">
        <form
          className="panel upload-form"
          onSubmit={(event) => {
            event.preventDefault()
            if (disabled) return
            const idError = validateBoxId(boxId)
            setBoxError(idError)
            if (!file) setFileError('Selecciona una fotografía para analizar.')
            if (idError || !file) return
            void analyze(boxId, file, productType)
          }}
        >
          <div className="panel-heading">
            <div>
              <h2>Datos de la inspección</h2>
              <p>Un producto, una fotografía, una evaluación.</p>
            </div>
            <ScanLine size={21} className="text-blue" />
          </div>
          <div className="upload-form-body">
            <ProductSelect
              value={productType}
              disabled={pending}
              onChange={(value) => {
                if (value) setProductType(value)
              }}
            />
            <label className="field">
              <span>
                {productType === 'BOX'
                  ? 'Identificador de caja'
                  : 'Identificador de producto'}{' '}
                <span className="required">*</span>
              </span>
              <input
                value={boxId}
                maxLength={100}
                disabled={pending}
                placeholder="Introduce el identificador del producto"
                aria-invalid={Boolean(boxError)}
                aria-describedby={boxError ? 'box-error' : 'box-hint'}
                onChange={(e) => {
                  setBoxId(e.target.value)
                  setBoxError(null)
                }}
              />
            </label>
            <p id="box-hint" className="field-hint">
              Hasta 100 caracteres. Puedes volver a inspeccionar el mismo
              producto.
            </p>
            {boxError && (
              <p id="box-error" className="field-error" role="alert">
                {boxError}
              </p>
            )}
            <div className="upload-label">
              Fotografía del producto <span className="required">*</span>
            </div>
            <div
              className={`drop-zone ${dragging ? 'is-dragging' : ''} ${file ? 'has-preview' : ''}`}
              onDragOver={(e) => {
                e.preventDefault()
                if (!disabled) setDragging(true)
              }}
              onDragLeave={() => setDragging(false)}
              onDrop={(e) => {
                e.preventDefault()
                setDragging(false)
                if (!disabled) void selectFiles(e.dataTransfer.files)
              }}
              aria-busy={validating}
            >
              {file && preview ? (
                <div className="preview-container">
                  <img
                    src={preview}
                    alt="Vista previa de la fotografía seleccionada"
                  />
                  <button
                    type="button"
                    className="remove-image icon-button"
                    disabled={pending}
                    aria-label="Quitar fotografía"
                    onClick={() => {
                      selectionVersion.current += 1
                      setFile(null)
                      setPreview(null)
                      setFileError(null)
                    }}
                  >
                    <X size={18} />
                  </button>
                </div>
              ) : (
                <div className="drop-content">
                  <div className="upload-icon">
                    {validating ? (
                      <LoaderCircle size={29} className="spin" />
                    ) : (
                      <ImagePlus size={29} />
                    )}
                  </div>
                  <strong>
                    {validating
                      ? 'Validando fotografía…'
                      : 'Arrastra tu fotografía aquí'}
                  </strong>
                  <p>o selecciónala desde tu equipo</p>
                </div>
              )}
              <input
                ref={input}
                id="image-upload"
                type="file"
                className="sr-only"
                accept="image/jpeg,image/png,.jpg,.jpeg,.png"
                disabled={disabled}
                onChange={(e) => void selectFiles(e.target.files)}
                aria-label="Seleccionar fotografía"
                aria-invalid={Boolean(fileError)}
                aria-describedby={
                  fileError ? 'image-limits image-error' : 'image-limits'
                }
              />
              <button
                className="button secondary"
                type="button"
                disabled={disabled}
                onClick={() => input.current?.click()}
              >
                <Upload size={16} />
                {file ? 'Cambiar fotografía' : 'Seleccionar archivo'}
              </button>
              <p id="image-limits" className="upload-limits">
                JPG o PNG · Máximo 5 MiB · Hasta 20 MP
              </p>
            </div>
            {file && (
              <div className="selected-file">
                <Check size={16} />
                <span>{file.name}</span>
                <small>{(file.size / 1024 / 1024).toFixed(2)} MiB</small>
              </div>
            )}
            {fileError && (
              <p id="image-error" className="field-error" role="alert">
                {fileError}
              </p>
            )}
            {error && <ErrorState message={error} />}
            {pending && (
              <div className="analysis-progress" role="status">
                <LoaderCircle className="spin" size={24} />
                <div>
                  <strong>La IA está analizando la fotografía</strong>
                  <p>
                    El proceso puede tardar. Mantén esta pestaña abierta; el
                    resultado se guardará al terminar.
                  </p>
                </div>
              </div>
            )}
          </div>
          <div className="upload-submit">
            <span>
              <ShieldNote />
              Evaluación preliminar
            </span>
            <button
              className="button primary"
              type="submit"
              disabled={disabled}
            >
              {pending ? (
                <LoaderCircle size={18} className="spin" />
              ) : (
                <ScanLine size={18} />
              )}
              {pending
                ? 'Analizando…'
                : validating
                  ? 'Validando fotografía…'
                  : productType === 'BOX'
                    ? 'Analizar caja'
                    : 'Analizar cable USB'}
            </button>
          </div>
        </form>
        <aside className="upload-guidance">
          <section className="panel">
            <div className="panel-heading">
              <h2>Una buena foto hace la diferencia</h2>
            </div>
            <div className="photo-tips">
              <div>
                <Sun size={21} />
                <div>
                  <h3>Iluminación uniforme</h3>
                  <p>Evita sombras fuertes, reflejos y zonas oscuras.</p>
                </div>
              </div>
              <div>
                <Camera size={21} />
                <div>
                  <h3>El producto completo y enfocado</h3>
                  <p>
                    Incluye las superficies y los conectores que quieres
                    inspeccionar.
                  </p>
                </div>
              </div>
              <div>
                <ScanLine size={21} />
                <div>
                  <h3>Detalles visibles</h3>
                  <p>
                    Acerca los posibles daños sin perder el contexto del
                    producto.
                  </p>
                </div>
              </div>
            </div>
          </section>
          <div className="guidance-note">
            <h3>¿Qué puede detectar?</h3>
            <p>
              {productDefects[productType]
                .map((type) => defectLabels[type])
                .join(', ')}
              .
            </p>
            <p>
              {productType === 'BOX'
                ? 'Una fotografía no permite evaluar daños internos ni todas las caras de una caja.'
                : 'La inspección es visual: no verifica carga, transmisión de datos, continuidad, funcionamiento ni conformidad eléctrica. Incluye el cable y sus conectores USB-A, USB-C o micro-USB.'}
            </p>
          </div>
        </aside>
      </div>
    </>
  )
}

function ShieldNote() {
  return <Check size={15} aria-hidden="true" />
}
