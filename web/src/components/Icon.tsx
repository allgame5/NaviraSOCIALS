import { useEffect, useState, type CSSProperties } from 'react'

/** Dieselben Symbole wie in der Mod: Die Bilddatei wird als Maske benutzt und in der Textfarbe gefüllt. */
export function Icon({ name, size }: { name: string; size?: number }) {
  return <i className="icon" style={{ '--src': `url(/icons/${name}.png)`, ...(size ? { width: size, height: size } : {}) } as CSSProperties} aria-hidden="true" />
}

/** Woher die Köpfe kommen; wird beim Start einmal gesetzt. */
let source: ((id: string) => Promise<string>) | null = null
export const setSkins = (fn: (id: string) => Promise<string>): void => { source = fn }

/** Kopf des Minecraft-Skins: zwei Ausschnitte derselben Datei, Mütze über dem Gesicht. */
export function Head({ id, small }: { id: string; small?: boolean }) {
  const [src, setSrc] = useState('')
  useEffect(() => {
    let alive = true
    source?.(id).then((u) => { if (alive) setSrc(u) }, () => {})
    return () => { alive = false }
  }, [id])
  const url = src ? `url(${src})` : 'none'
  return (
    <span
      className={small ? 'head small' : 'head'}
      style={{ backgroundImage: `${url}, ${url}`, backgroundPosition: '71.4286% 14.2857%, 14.2857% 14.2857%', backgroundSize: '800% 800%' }}
    />
  )
}
