-- Fase 11 / v0.8.0. EJECUCIÓN MANUAL, una vez, después de 007–010.
-- Revisar MULTI_PRODUCT.md. No ejecutar contra producción durante las pruebas.
-- Preflight de solo lectura recomendado:
-- SELECT c.conname, pg_get_constraintdef(c.oid) FROM pg_constraint c
-- WHERE c.conrelid IN ('public.inspections'::regclass,'public.defects'::regclass);
-- SELECT type,count(*) FROM public.defects GROUP BY type;
-- SELECT column_name,data_type,udt_name FROM information_schema.columns
-- WHERE table_schema='public' AND table_name IN ('inspections','defects','quality_documents');
-- Registrar count(*) de inspections/defects y conservar respaldo antes de ejecutar.
BEGIN;
-- Impide escrituras durante el cambio de restricciones; no reconstruye tablas.
LOCK TABLE public.inspections, public.defects, public.quality_documents IN SHARE ROW EXCLUSIVE MODE;
DO $$
DECLARE type_column smallint; storage_type oid; constraint_row record;
BEGIN
  SELECT attnum,atttypid INTO type_column,storage_type FROM pg_attribute
    WHERE attrelid='public.defects'::regclass AND attname='type' AND NOT attisdropped;
  IF storage_type IS NULL OR storage_type NOT IN ('text'::regtype,'varchar'::regtype) THEN
    RAISE EXCEPTION 'Se requiere defects.type text/varchar. Revisar el esquema real; no se cambia un enum/domain automáticamente.';
  END IF;
  IF EXISTS (SELECT 1 FROM public.defects WHERE type NOT IN
      ('DENT','TEAR','DEFORMATION','OPEN_PACKAGING','LABEL_ISSUE')) THEN
    RAISE EXCEPTION 'Hay categorías históricas inesperadas. Revisar datos antes de migrar; no se elimina información.';
  END IF;
  -- Solo reemplaza listas de categorías conocidas. No elimina CHECK de gravedad/estado.
  FOR constraint_row IN SELECT conname,conkey,pg_get_constraintdef(oid) AS definition
      FROM pg_constraint WHERE conrelid='public.defects'::regclass AND contype='c'
      AND type_column=ANY(conkey)
  LOOP
    IF constraint_row.definition ~ '(DENT|TEAR|DEFORMATION|OPEN_PACKAGING|LABEL_ISSUE)' THEN
      IF cardinality(constraint_row.conkey)<>1 THEN
        RAISE EXCEPTION 'CHECK combinado %: revisar manualmente antes de ampliar categorías.',constraint_row.conname;
      END IF;
      EXECUTE format('ALTER TABLE public.defects DROP CONSTRAINT %I',constraint_row.conname);
    ELSE
      RAISE EXCEPTION 'CHECK de categoría no reconocido %: revisar antes de ampliar categorías.',constraint_row.conname;
    END IF;
  END LOOP;
END $$;

-- Identificador general compatible: box_id conserva TODOS los valores, UUID y referencias.
ALTER TABLE public.inspections ADD COLUMN product_type varchar(16) NOT NULL DEFAULT 'BOX';
ALTER TABLE public.inspections ADD CONSTRAINT inspections_product_type_check CHECK (product_type IN ('BOX','USB_CABLE'));
ALTER TABLE public.defects ADD CONSTRAINT defects_product_categories_check CHECK (type IN
 ('DENT','TEAR','DEFORMATION','OPEN_PACKAGING','LABEL_ISSUE',
  'INSULATION_DAMAGE','EXPOSED_WIRES','CONNECTOR_DAMAGE','STRAIN_RELIEF_DAMAGE','VISIBLE_CORROSION','CABLE_CUT'));
CREATE INDEX inspections_product_date_idx ON public.inspections(product_type,analyzed_at DESC,id DESC);
CREATE INDEX defects_type_inspection_idx ON public.defects(type,inspection_id);

-- Defensa adicional a la validación Java. No admite reclasificar inspecciones guardadas.
CREATE FUNCTION public.visionguard_immutable_product() RETURNS trigger LANGUAGE plpgsql
SET search_path = pg_catalog, public AS $$
BEGIN
  IF NEW.product_type IS DISTINCT FROM OLD.product_type THEN
    RAISE EXCEPTION 'El tipo de producto de una inspección es inmutable' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER inspections_immutable_product BEFORE UPDATE OF product_type ON public.inspections
FOR EACH ROW EXECUTE FUNCTION public.visionguard_immutable_product();
CREATE FUNCTION public.visionguard_defect_product() RETURNS trigger LANGUAGE plpgsql
SET search_path = pg_catalog, public AS $$
DECLARE product varchar(16);
BEGIN
  SELECT product_type INTO product FROM public.inspections WHERE id=NEW.inspection_id FOR SHARE;
  IF product IS NULL OR NOT (
    (product='BOX' AND NEW.type IN ('DENT','TEAR','DEFORMATION','OPEN_PACKAGING','LABEL_ISSUE')) OR
    (product='USB_CABLE' AND NEW.type IN ('INSULATION_DAMAGE','EXPOSED_WIRES','CONNECTOR_DAMAGE',
      'STRAIN_RELIEF_DAMAGE','VISIBLE_CORROSION','CABLE_CUT'))) THEN
    RAISE EXCEPTION 'Categoría incompatible con el producto' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER defects_product_validation BEFORE INSERT OR UPDATE OF type,inspection_id ON public.defects
FOR EACH ROW EXECUTE FUNCTION public.visionguard_defect_product();

-- Antes de fase 11 solo existían cajas: clasificación conservadora BOX, incluido DEMO.
-- No modifica PDF, chunks, embeddings ni citas. NULL queda excluido de recuperación.
ALTER TABLE public.quality_documents ADD COLUMN product_type varchar(16) DEFAULT 'BOX';
ALTER TABLE public.quality_documents ADD CONSTRAINT quality_documents_product_type_check
 CHECK (product_type IN ('BOX','USB_CABLE','GENERAL'));
CREATE INDEX quality_documents_product_status_idx ON public.quality_documents(product_type,status);
COMMENT ON COLUMN public.inspections.box_id IS 'Identificador de producto; nombre histórico conservado por compatibilidad HTTP/SQL.';
COMMENT ON COLUMN public.quality_documents.product_type IS 'BOX/USB_CABLE/GENERAL. NULL no clasificado: nunca recuperable.';
COMMIT;

-- Verificación manual de SOLO LECTURA tras confirmar la transacción:
-- SELECT product_type,count(*) FROM public.inspections GROUP BY product_type;
-- SELECT product_type,count(*) FROM public.quality_documents GROUP BY product_type;
-- SELECT count(*) FROM public.defects; -- debe coincidir con el conteo anterior
-- SELECT count(*) FROM public.defects d JOIN public.inspections i ON i.id=d.inspection_id
-- WHERE (i.product_type='BOX' AND d.type NOT IN ('DENT','TEAR','DEFORMATION','OPEN_PACKAGING','LABEL_ISSUE'))
-- OR (i.product_type='USB_CABLE' AND d.type NOT IN ('INSULATION_DAMAGE','EXPOSED_WIRES','CONNECTOR_DAMAGE',
-- 'STRAIN_RELIEF_DAMAGE','VISIBLE_CORROSION','CABLE_CUT')); -- debe ser 0
