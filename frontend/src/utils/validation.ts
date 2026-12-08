export const MAX_IMAGE_BYTES = 5 * 1024 * 1024
export const MAX_IMAGE_PIXELS = 20_000_000

export function validateImage(file: File): string | null {
  if (
    !['image/jpeg', 'image/png'].includes(file.type) ||
    !/\.(jpe?g|png)$/i.test(file.name)
  ) {
    return 'Selecciona una fotografía en formato JPG o PNG.'
  }
  if (file.size === 0) return 'La fotografía está vacía.'
  if (file.size > MAX_IMAGE_BYTES)
    return 'La fotografía no puede superar 5 MiB.'
  return null
}

export async function validateImageContent(file: File): Promise<string | null> {
  const url = URL.createObjectURL(file)
  try {
    return await new Promise((resolve) => {
      const image = new Image()
      image.onload = () =>
        resolve(
          image.naturalWidth * image.naturalHeight > MAX_IMAGE_PIXELS
            ? 'La fotografía no puede superar 20 millones de píxeles.'
            : null,
        )
      image.onerror = () =>
        resolve(
          'No se pudo abrir la fotografía. El archivo puede estar dañado.',
        )
      image.src = url
    })
  } finally {
    URL.revokeObjectURL(url)
  }
}

export function validateBoxId(value: string) {
  if (!value.trim()) return 'Introduce el identificador del producto.'
  const hasControlCharacters = Array.from(value).some((character) => {
    const code = character.charCodeAt(0)
    return code < 32 || (code >= 127 && code <= 159)
  })
  if (value.length > 100 || hasControlCharacters) {
    return 'El identificador admite hasta 100 caracteres y no permite caracteres de control.'
  }
  return null
}
