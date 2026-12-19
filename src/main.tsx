import '@fontsource-variable/host-grotesk/wght.css'
import '@fontsource-variable/jetbrains-mono/wght.css'
import { createRoot } from 'react-dom/client'
import { App } from './App'
import './styles.css'

const show = () => createRoot(document.getElementById('root')!).render(<App />)
document.fonts.load('13px "JetBrains Mono Variable"').then(show, show)
