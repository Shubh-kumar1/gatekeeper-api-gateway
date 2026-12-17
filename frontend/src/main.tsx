import {createRoot} from 'react-dom/client'
import '@fontsource/ibm-plex-sans/400.css'
import '@fontsource/ibm-plex-sans/500.css'
import '@fontsource/ibm-plex-sans/600.css'
import '@fontsource/ibm-plex-mono/400.css'
import '@fontsource/ibm-plex-mono/500.css'
import './style.css'
import App from './App'
import {Live} from './Live'
createRoot(document.getElementById('root')!).render(new URLSearchParams(location.search).has('live') ? <Live/> : <App />)

