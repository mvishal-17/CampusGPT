import { createElement, useEffect, useRef, useState } from 'react'
import {
  ArrowUp,
  BookMarked,
  BookOpen,
  Check,
  ChevronDown,
  CircleHelp,
  Download,
  FileText,
  FileSpreadsheet,
  FolderOpen,
  GraduationCap,
  Image as ImageIcon,
  LoaderCircle,
  LogOut,
  Menu,
  MessageSquare,
  Moon,
  MoreHorizontal,
  PanelLeftClose,
  Paperclip,
  Pencil,
  Presentation,
  Plus,
  Search,
  Settings,
  Sun,
  Trash2,
  X,
} from 'lucide-react'
import ReactMarkdown from 'react-markdown'
import remarkGfm from 'remark-gfm'
import AuthScreen from './AuthScreen'
import { api, clearAuthentication } from './api'
import './App.css'

const suggestions = [
  {
    icon: BookOpen,
    title: 'Explain a concept',
    detail: 'Break down a difficult topic step by step.',
  },
  {
    icon: FileText,
    title: 'Study my documents',
    detail: 'Ask questions from your uploaded study materials.',
  },
  {
    icon: GraduationCap,
    title: 'Prepare for an exam',
    detail: 'Practise with exam-style questions.',
  },
]

const messageFromApi = (message) => ({
  id: message.id,
  role: message.role.toLowerCase(),
  text: message.content,
  createdAt: message.createdAt,
})

const preprocessMarkdown = (markdown) => {
  let codeFence = null

  return markdown.split('\n').map((line) => {
    const fenceMatch = line.match(/^\s{0,3}(`{3,}|~{3,})/)
    if (fenceMatch) {
      const marker = fenceMatch[1][0]
      const length = fenceMatch[1].length
      if (!codeFence) {
        codeFence = { marker, length }
      } else if (marker === codeFence.marker && length >= codeFence.length) {
        codeFence = null
      }
      return line
    }

    if (codeFence) return line
    return line.replace(/<\s*br\s*\/?\s*>/gi, '; ')
  }).join('\n')
}

const titleFromMessage = (text) =>
  text.length > 60 ? `${text.slice(0, 57).trimEnd()}…` : text

const configuredUploadLimit = Number(import.meta.env.VITE_MAX_UPLOAD_SIZE_BYTES)
const MAX_UPLOAD_SIZE_BYTES = Number.isFinite(configuredUploadLimit) && configuredUploadLimit > 0
  ? configuredUploadLimit
  : 200 * 1024 * 1024
const MAX_UPLOAD_SIZE_MB = Math.ceil(MAX_UPLOAD_SIZE_BYTES / (1024 * 1024))
const SUPPORTED_DOCUMENT_EXTENSIONS = new Set([
  '.pdf', '.docx', '.pptx', '.xlsx', '.txt', '.md', '.jpg', '.jpeg', '.png',
])

const documentExtension = (fileName = '') => {
  const dot = fileName.lastIndexOf('.')
  return dot < 0 ? '' : fileName.slice(dot).toLowerCase()
}

const documentTypeLabel = (fileName = '', contentType = '') => (
  documentExtension(fileName).slice(1).toUpperCase() || contentType || 'Document'
)

const DocumentTypeIcon = ({ fileName, size = 17 }) => {
  const extension = documentExtension(fileName)
  const Icon = extension === '.xlsx'
    ? FileSpreadsheet
    : extension === '.pptx'
      ? Presentation
      : ['.jpg', '.jpeg', '.png'].includes(extension)
        ? ImageIcon
        : FileText
  return <Icon size={size} />
}

function App() {
  const [message, setMessage] = useState('')
  const [activeChatId, setActiveChatId] = useState(null)
  const [chats, setChats] = useState([])
  const [messagesByChat, setMessagesByChat] = useState({})
  const [sidebarOpen, setSidebarOpen] = useState(true)
  const [subjects, setSubjects] = useState([])
  const [documents, setDocuments] = useState([])
  const [displayedDocuments, setDisplayedDocuments] = useState([])
  const [documentFilterId, setDocumentFilterId] = useState('')
  const [selectedSubjectId, setSelectedSubjectId] = useState('')
  const [loadingDocumentFilter, setLoadingDocumentFilter] = useState(false)
  const [attachmentDialogOpen, setAttachmentDialogOpen] = useState(false)
  const [attachmentDocuments, setAttachmentDocuments] = useState([])
  const [selectedDocumentIds, setSelectedDocumentIds] = useState([])
  const [loadingAttachmentDocuments, setLoadingAttachmentDocuments] = useState(false)
  const [showSubjectMenu, setShowSubjectMenu] = useState(false)
  const [view, setView] = useState('chat')
  const [darkMode, setDarkMode] = useState(false)
  const [isAuthenticated, setIsAuthenticated] = useState(
    () => Boolean(localStorage.getItem('campusgpt_token')),
  )
  const [currentUser, setCurrentUser] = useState(() => {
    try {
      return JSON.parse(localStorage.getItem('campusgpt_user') || 'null')
    } catch {
      return null
    }
  })
  const [authNotice, setAuthNotice] = useState('')
  const [busy, setBusy] = useState(false)
  const [loadingApp, setLoadingApp] = useState(false)
  const [loadingHistory, setLoadingHistory] = useState(false)
  const [uploading, setUploading] = useState(false)
  const [uploadStatus, setUploadStatus] = useState('')
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [subjectDialog, setSubjectDialog] = useState(null)
  const [subjectDetails, setSubjectDetails] = useState(null)
  const [subjectName, setSubjectName] = useState('')
  const [subjectDescription, setSubjectDescription] = useState('')
  const [documentDetails, setDocumentDetails] = useState(null)
  const [documentPreview, setDocumentPreview] = useState(null)
  const [editingChatId, setEditingChatId] = useState(null)
  const [chatTitle, setChatTitle] = useState('')
  const [profile, setProfile] = useState({ name: '', email: '' })
  const [account, setAccount] = useState(null)
  const [passwordForm, setPasswordForm] = useState({
    currentPassword: '',
    newPassword: '',
  })
  const [profileBusy, setProfileBusy] = useState(false)

  const fileInputRef = useRef(null)
  const documentFilterRequest = useRef(0)
  const toastTimer = useRef(null)
  const messages = activeChatId ? messagesByChat[activeChatId] || [] : []
  const activeChat = chats.find((chat) => chat.id === activeChatId)
  const selectedSubject = subjects.find(
    (item) => String(item.id) === String(selectedSubjectId),
  )
  const selectedChatDocuments = documents.filter((item) => (
    selectedDocumentIds.includes(String(item.id))
  ))

  const showNotice = (text) => {
    setNotice(text)
    window.clearTimeout(toastTimer.current)
    toastTimer.current = window.setTimeout(() => setNotice(''), 3500)
  }

  const showError = (reason) => {
    setError(reason?.message || 'Something went wrong. Please try again.')
  }

  const refreshDocumentLists = async (filterId = documentFilterId) => {
    const requestId = documentFilterRequest.current
    const allDocuments = await api.listDocuments()
    setDocuments(allDocuments)
    if (requestId !== documentFilterRequest.current) return allDocuments
    if (filterId) {
      setDisplayedDocuments([])
      const filteredDocuments = await api.listDocuments(filterId)
      if (requestId === documentFilterRequest.current) {
        setDisplayedDocuments(filteredDocuments)
      }
    } else {
      if (requestId === documentFilterRequest.current) {
        setDisplayedDocuments(allDocuments)
      }
    }
    return allDocuments
  }

  const changeDocumentFilter = async (filterId) => {
    const requestId = ++documentFilterRequest.current
    setDocumentFilterId(filterId)
    setDisplayedDocuments([])
    setLoadingDocumentFilter(true)
    setError('')
    try {
      const filteredDocuments = await api.listDocuments(filterId || undefined)
      if (requestId === documentFilterRequest.current) {
        setDisplayedDocuments(filteredDocuments)
      }
    } catch (reason) {
      if (requestId === documentFilterRequest.current) showError(reason)
    } finally {
      if (requestId === documentFilterRequest.current) setLoadingDocumentFilter(false)
    }
  }

  const selectChatSubject = (subjectId, closeSidebar = false) => {
    setSelectedSubjectId(subjectId)
    setSelectedDocumentIds([])
    setAttachmentDialogOpen(false)
    setShowSubjectMenu(false)
    if (closeSidebar) setSidebarOpen(false)
  }

  const logout = (nextNotice = '') => {
    documentFilterRequest.current += 1
    clearAuthentication()
    setIsAuthenticated(false)
    setCurrentUser(null)
    setChats([])
    setSubjects([])
    setDocuments([])
    setDisplayedDocuments([])
    setMessagesByChat({})
    setActiveChatId(null)
    setSelectedSubjectId('')
    setDocumentFilterId('')
    setSelectedDocumentIds([])
    setAttachmentDocuments([])
    setAttachmentDialogOpen(false)
    setLoadingDocumentFilter(false)
    setSubjectDialog(null)
    setSubjectDetails(null)
    setDocumentDetails(null)
    setDocumentPreview(null)
    setEditingChatId(null)
    setView('chat')
    setAuthNotice(nextNotice)
    setError('')
  }

  useEffect(() => {
    const handleUnauthorized = () => {
      documentFilterRequest.current += 1
      setIsAuthenticated(false)
      setCurrentUser(null)
      setChats([])
      setSubjects([])
      setDocuments([])
      setDisplayedDocuments([])
      setMessagesByChat({})
      setActiveChatId(null)
      setSelectedSubjectId('')
      setDocumentFilterId('')
      setSelectedDocumentIds([])
      setAttachmentDocuments([])
      setAttachmentDialogOpen(false)
      setLoadingDocumentFilter(false)
      setSubjectDialog(null)
      setSubjectDetails(null)
      setDocumentDetails(null)
      setDocumentPreview(null)
      setEditingChatId(null)
      setView('chat')
      setError('')
      setAuthNotice('Your session expired. Please sign in again.')
    }

    window.addEventListener('campusgpt:unauthorized', handleUnauthorized)
    return () => window.removeEventListener('campusgpt:unauthorized', handleUnauthorized)
  }, [])

  useEffect(() => {
    if (!isAuthenticated) return undefined

    let active = true
    const filterRequestId = documentFilterRequest.current
    setLoadingApp(true)
    Promise.all([
      api.getProfile(),
      api.listChats(),
      api.listSubjects(),
      api.listDocuments(),
    ])
      .then(([user, chatList, subjectList, documentList]) => {
        if (!active) return
        setCurrentUser(user)
        setProfile({ name: user.name, email: user.email })
        localStorage.setItem('campusgpt_user', JSON.stringify(user))
        setChats(chatList)
        setSubjects(subjectList)
        setDocuments(documentList)
        if (filterRequestId === documentFilterRequest.current) {
          setDisplayedDocuments(documentList)
        }
      })
      .catch(showError)
      .finally(() => {
        if (active) setLoadingApp(false)
      })

    return () => {
      active = false
    }
  }, [isAuthenticated])

  useEffect(() => {
    if (!isAuthenticated) return undefined
    const hasActiveProcessing = documents.some((item) => (
      item.processingStatus === 'PENDING'
      || item.processingStatus === 'PROCESSING'
    ))
    if (!hasActiveProcessing) return undefined

    const timer = window.setInterval(() => {
      const filterRequestId = documentFilterRequest.current
      const filterId = documentFilterId
      Promise.all([
        api.listDocuments(),
        filterId ? api.listDocuments(filterId) : Promise.resolve(null),
      ])
        .then(([documentList, filteredList]) => {
          setDocuments(documentList)
          if (filterRequestId === documentFilterRequest.current) {
            setDisplayedDocuments(filteredList || documentList)
          }
        })
        .catch(() => {})
    }, 5000)
    return () => window.clearInterval(timer)
  }, [isAuthenticated, documents, documentFilterId])

  useEffect(() => () => window.clearTimeout(toastTimer.current), [])

  useEffect(() => {
    const url = documentPreview?.url
    return () => {
      if (url) URL.revokeObjectURL(url)
    }
  }, [documentPreview?.url])

  const startNewChat = () => {
    setActiveChatId(null)
    setMessage('')
    setSelectedDocumentIds([])
    setView('chat')
    setShowSubjectMenu(false)
    setAttachmentDialogOpen(false)
    setError('')
  }

  const openChat = async (chat) => {
    setActiveChatId(chat.id)
    setView('chat')
    setMessage('')
    setSelectedDocumentIds([])
    setAttachmentDialogOpen(false)
    setError('')
    setLoadingHistory(true)
    try {
      const [chatDetails, history] = await Promise.all([
        api.getChat(chat.id),
        api.listMessages(chat.id),
      ])
      setChats((current) => current.map((item) => (
        item.id === chat.id ? chatDetails : item
      )))
      setMessagesByChat((current) => ({
        ...current,
        [chat.id]: history.map(messageFromApi),
      }))
    } catch (reason) {
      showError(reason)
    } finally {
      setLoadingHistory(false)
    }
  }

  const sendMessage = async () => {
    const content = message.trim()
    if (!content || busy) return

    setBusy(true)
    setError('')
    try {
      let chat = activeChat
      if (!chat) {
        chat = await api.createChat({ title: titleFromMessage(content) })
        setChats((current) => [chat, ...current])
        setActiveChatId(chat.id)
        setMessagesByChat((current) => ({ ...current, [chat.id]: [] }))
      }

      const saved = await api.createMessage(chat.id, {
        content,
        subjectId: selectedSubjectId ? Number(selectedSubjectId) : null,
        documentIds: selectedDocumentIds.map(Number),
      })
      const history = await api.listMessages(chat.id)
      setMessagesByChat((current) => ({
        ...current,
        [chat.id]: history.map(messageFromApi),
      }))
      setChats((current) => current.map((item) => (
        item.id === chat.id ? { ...item, updatedAt: saved.createdAt } : item
      )).sort((a, b) => new Date(b.updatedAt) - new Date(a.updatedAt)))
      setMessage('')
    } catch (reason) {
      showError(reason)
    } finally {
      setBusy(false)
    }
  }

  const handleKeyDown = (event) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault()
      sendMessage()
    }
  }

  const openProfile = async () => {
    setView('profile')
    if (window.matchMedia('(max-width: 760px)').matches) {
      setSidebarOpen(false)
    }
    setError('')
    setProfileBusy(true)
    try {
      const [user, accountInfo] = await Promise.all([
        api.getProfile(),
        api.getAccount(),
      ])
      setCurrentUser(user)
      setProfile({ name: user.name, email: user.email })
      setAccount(accountInfo)
    } catch (reason) {
      showError(reason)
    } finally {
      setProfileBusy(false)
    }
  }

  const saveProfile = async (event) => {
    event.preventDefault()
    setProfileBusy(true)
    setError('')
    try {
      const updated = await api.updateProfile(profile)
      if (updated.email.toLowerCase() !== currentUser.email.toLowerCase()) {
        logout('Your email was updated. Sign in again with your new email address.')
        return
      }
      setCurrentUser(updated)
      localStorage.setItem('campusgpt_user', JSON.stringify(updated))
      showNotice('Profile updated.')
    } catch (reason) {
      showError(reason)
    } finally {
      setProfileBusy(false)
    }
  }

  const changePassword = async (event) => {
    event.preventDefault()
    setProfileBusy(true)
    setError('')
    try {
      await api.changePassword(passwordForm)
      setPasswordForm({ currentPassword: '', newPassword: '' })
      showNotice('Password changed successfully.')
    } catch (reason) {
      showError(reason)
    } finally {
      setProfileBusy(false)
    }
  }

  const openSubjectDialog = (mode, subject = null) => {
    setSubjectDialog({ mode, subject })
    setSubjectName(subject?.name || '')
    setSubjectDescription(subject?.description || '')
    setError('')
  }

  const saveSubject = async (event) => {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      if (subjectDialog.mode === 'edit') {
        const updated = await api.updateSubject(subjectDialog.subject.id, {
          name: subjectName,
          description: subjectDescription,
        })
        setSubjects((current) => current.map((item) => (
          item.id === updated.id ? updated : item
        )))
        showNotice('Subject updated.')
      } else {
        const created = await api.createSubject({
          name: subjectName,
          description: subjectDescription,
        })
        setSubjects((current) => [created, ...current])
        selectChatSubject(String(created.id))
        showNotice('Subject created.')
      }
      setSubjectDialog(null)
    } catch (reason) {
      showError(reason)
    } finally {
      setBusy(false)
    }
  }

  const deleteSubject = async (subject) => {
    if (!window.confirm(`Delete “${subject.name}”? Subjects with documents cannot be deleted.`)) return
    setError('')
    try {
      await api.deleteSubject(subject.id)
      setSubjects((current) => current.filter((item) => item.id !== subject.id))
      if (String(subject.id) === String(selectedSubjectId)) selectChatSubject('')
      if (String(subject.id) === String(documentFilterId)) {
        documentFilterRequest.current += 1
        setDocumentFilterId('')
        setLoadingDocumentFilter(false)
        setDisplayedDocuments(documents)
      }
      showNotice('Subject deleted.')
    } catch (reason) {
      showError(reason)
    }
  }

  const showSubject = async (subject) => {
    setSubjectDetails({ loading: true })
    try {
      setSubjectDetails(await api.getSubject(subject.id))
    } catch (reason) {
      setSubjectDetails(null)
      showError(reason)
    }
  }

  const handleFileSelection = async (event) => {
    const files = Array.from(event.target.files || [])
    event.target.value = ''
    if (!files.length) return
    if (!selectedSubjectId) {
      setError('Choose a subject before uploading a document.')
      return
    }

    const unsupportedFile = files.find(
      (file) => !SUPPORTED_DOCUMENT_EXTENSIONS.has(documentExtension(file.name)),
    )
    if (unsupportedFile) {
      setError('Supported formats: PDF, DOCX, PPTX, XLSX, TXT, MD, JPG, JPEG and PNG.')
      return
    }
    if (files.some((file) => file.size === 0)) {
      setError('Empty files cannot be uploaded.')
      return
    }
    if (files.some((file) => file.size > MAX_UPLOAD_SIZE_BYTES)) {
      setError(`Each file must be no larger than ${MAX_UPLOAD_SIZE_MB} MB.`)
      return
    }

    setUploading(true)
    setUploadStatus(`Uploading ${files.length} document${files.length === 1 ? '' : 's'}…`)
    setError('')
    let uploadedCount = 0
    try {
      for (const file of files) {
        setUploadStatus(`Uploading ${file.name}…`)
        await api.uploadDocument(selectedSubjectId, file)
        uploadedCount += 1
      }
      await refreshDocumentLists()
      if (attachmentDialogOpen && selectedSubjectId) {
        setAttachmentDocuments(await api.listDocuments(selectedSubjectId))
      }
      setUploadStatus('')
      showNotice(`${uploadedCount} document${uploadedCount === 1 ? '' : 's'} uploaded.`)
    } catch (reason) {
      setUploadStatus('')
      showError(reason)
      if (uploadedCount > 0) {
        try {
          await refreshDocumentLists()
          if (attachmentDialogOpen && selectedSubjectId) {
            setAttachmentDocuments(await api.listDocuments(selectedSubjectId))
          }
        } catch (refreshError) {
          showError(refreshError)
        }
      }
    } finally {
      setUploading(false)
    }
  }

  const viewSubjectDocuments = async (subject) => {
    const subjectId = String(subject.id)
    setSelectedSubjectId(subjectId)
    setSelectedDocumentIds([])
    setAttachmentDialogOpen(false)
    setView('documents')
    await changeDocumentFilter(subjectId)
  }

  const navigateToView = (nextView) => {
    setView(nextView)
    if (window.matchMedia('(max-width: 760px)').matches) {
      setSidebarOpen(false)
    }
  }

  const openAttachmentDialog = async () => {
    if (!selectedSubjectId) {
      setError('Select a subject before attaching documents.')
      setShowSubjectMenu(true)
      return
    }
    setAttachmentDialogOpen(true)
    setLoadingAttachmentDocuments(true)
    setError('')
    try {
      setAttachmentDocuments(await api.listDocuments(selectedSubjectId))
    } catch (reason) {
      setAttachmentDialogOpen(false)
      showError(reason)
    } finally {
      setLoadingAttachmentDocuments(false)
    }
  }

  const toggleSelectedDocument = (documentId) => {
    const id = String(documentId)
    setSelectedDocumentIds((current) => (
      current.includes(id)
        ? current.filter((selectedId) => selectedId !== id)
        : [...current, id]
    ))
  }

  const showDocument = async (document) => {
    setDocumentDetails({ loading: true })
    try {
      setDocumentDetails(await api.getDocument(document.id))
    } catch (reason) {
      setDocumentDetails(null)
      showError(reason)
    }
  }

  const openDocument = async (document) => {
    if (document.contentType !== 'application/pdf'
        && documentExtension(document.fileName) !== '.pdf') {
      await downloadDocument(document)
      return
    }
    setDocumentPreview({ id: document.id, loading: true, fileName: document.fileName })
    try {
      const blob = await api.downloadDocument(document.id)
      setDocumentPreview({
        id: document.id,
        fileName: document.fileName,
        url: URL.createObjectURL(blob),
      })
    } catch (reason) {
      setDocumentPreview(null)
      showError(reason)
    }
  }

  const downloadDocument = async (document) => {
    try {
      const blob = await api.downloadDocument(document.id)
      const url = URL.createObjectURL(blob)
      const link = window.document.createElement('a')
      link.href = url
      link.download = document.fileName
      window.document.body.appendChild(link)
      link.click()
      link.remove()
      window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    } catch (reason) {
      showError(reason)
    }
  }

  const deleteDocument = async (document) => {
    if (!window.confirm(`Delete “${document.fileName}”? This cannot be undone.`)) return
    try {
      await api.deleteDocument(document.id)
      setDocuments((current) => current.filter((item) => item.id !== document.id))
      setDisplayedDocuments((current) => current.filter((item) => item.id !== document.id))
      setAttachmentDocuments((current) => current.filter((item) => item.id !== document.id))
      setSelectedDocumentIds((current) => current.filter((id) => id !== String(document.id)))
      if (documentDetails?.id === document.id) setDocumentDetails(null)
      if (documentPreview?.id === document.id) setDocumentPreview(null)
      showNotice('Document deleted.')
    } catch (reason) {
      showError(reason)
    }
  }

  const beginRenameChat = (event, chat) => {
    event.stopPropagation()
    setEditingChatId(chat.id)
    setChatTitle(chat.title)
  }

  const saveChatTitle = async (event) => {
    event.preventDefault()
    const chat = chats.find((item) => item.id === editingChatId)
    if (!chat || !chatTitle.trim()) return
    try {
      const updated = await api.renameChat(chat.id, { title: chatTitle.trim() })
      setChats((current) => current.map((item) => (
        item.id === updated.id ? updated : item
      )))
      setEditingChatId(null)
      showNotice('Chat renamed.')
    } catch (reason) {
      showError(reason)
    }
  }

  const deleteChat = async (event, chat) => {
    event.stopPropagation()
    if (!window.confirm(`Delete “${chat.title}” and its message history?`)) return
    try {
      await api.deleteChat(chat.id)
      setChats((current) => current.filter((item) => item.id !== chat.id))
      setMessagesByChat((current) => {
        const updated = { ...current }
        delete updated[chat.id]
        return updated
      })
      if (activeChatId === chat.id) startNewChat()
      showNotice('Chat deleted.')
    } catch (reason) {
      showError(reason)
    }
  }

  useEffect(() => {
    const handleGlobalKeyDown = (event) => {
      const modifier = event.ctrlKey || event.metaKey
      if (modifier && event.shiftKey && event.key.toLowerCase() === 'o') {
        event.preventDefault()
        startNewChat()
      }
      if (event.key === 'Escape') {
        setShowSubjectMenu(false)
        setAttachmentDialogOpen(false)
      }
    }
    window.addEventListener('keydown', handleGlobalKeyDown)
    return () => window.removeEventListener('keydown', handleGlobalKeyDown)
  }, [])

  if (!isAuthenticated) {
    return (
      <AuthScreen
        notice={authNotice}
        onAuthenticated={() => {
          setAuthNotice('')
          setIsAuthenticated(true)
        }}
      />
    )
  }

  const renderWorkspace = () => {
    if (view === 'subjects') {
      return (
        <section className="workspace-page">
          <div className="workspace-heading">
            <div>
              <h1>My subjects</h1>
              <p>Organize your study materials by subject.</p>
            </div>
            <button className="primary-action" onClick={() => openSubjectDialog('create')}>
              <Plus size={16} /> Add subject
            </button>
          </div>
          {loadingApp ? <p className="workspace-empty">Loading subjects…</p> : subjects.length === 0 ? (
            <div className="workspace-empty">
              <BookMarked size={24} />
              <strong>No subjects yet</strong>
              <span>Create a subject to organize your documents.</span>
            </div>
          ) : (
            <div className="resource-grid">
              {subjects.map((item) => (
                <article className="resource-card" key={item.id}>
                  <div className="subject-card-heading">
                    <BookMarked size={19} />
                    <h2>{item.name}</h2>
                  </div>
                  <p>{item.description || 'No description'}</p>
                  <span className="resource-date">
                    Updated {new Date(item.updatedAt).toLocaleDateString()}
                  </span>
                  <div className="resource-actions">
                    <button onClick={() => viewSubjectDocuments(item)}><FolderOpen size={15} /> View documents</button>
                    <button onClick={() => showSubject(item)}><BookOpen size={15} /> Details</button>
                    <button onClick={() => openSubjectDialog('edit', item)} aria-label={`Rename ${item.name}`}>
                      <Pencil size={15} /> Edit
                    </button>
                    <button onClick={() => deleteSubject(item)} aria-label={`Delete ${item.name}`}>
                      <Trash2 size={15} /> Delete
                    </button>
                  </div>
                </article>
              ))}
            </div>
          )}
        </section>
      )
    }

    if (view === 'documents') {
      return (
        <section className="workspace-page">
          <div className="workspace-heading">
            <div>
              <h1>{documentFilterId
                ? `${subjects.find((item) => String(item.id) === String(documentFilterId))?.name || 'Subject'} documents`
                : 'My documents'}</h1>
              <p>Manage and filter your subject documents.</p>
            </div>
            <div className="document-upload-controls">
              <select
                aria-label="Filter documents by subject"
                value={documentFilterId}
                onChange={(event) => changeDocumentFilter(event.target.value)}
              >
                <option value="">All documents</option>
                {subjects.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}
              </select>
            </div>
          </div>
          {uploadStatus && <p className="inline-status" role="status">{uploadStatus}</p>}
          {loadingApp || loadingDocumentFilter ? <p className="workspace-empty">Loading documents…</p> : displayedDocuments.length === 0 ? (
            <div className="workspace-empty">
              <FolderOpen size={24} />
              <strong>{documentFilterId ? 'No documents for this subject yet' : 'No documents yet'}</strong>
              <span>Upload supported documents from the chat composer attachment dialog.</span>
            </div>
          ) : (
            <div className="resource-grid">
              {displayedDocuments.map((item) => (
                <article className="resource-card document-card" key={item.id}>
                  <button className="document-card-open" onClick={() => openDocument(item)}>
                    <DocumentTypeIcon fileName={item.fileName} size={19} />
                    <span>
                      <strong>{item.fileName}</strong>
                      <small>{documentTypeLabel(item.fileName, item.contentType)}</small>
                    </span>
                  </button>
                  <p>{item.subjectName} · {(item.sizeBytes / (1024 * 1024)).toFixed(2)} MB</p>
                  <span className="resource-date">
                    Uploaded {new Date(item.uploadedAt).toLocaleDateString()}
                  </span>
                  {item.processingStatus && (
                    <span className="resource-date">
                      Processing: {item.processingStatus.toLowerCase()}
                    </span>
                  )}
                  <div className="resource-actions">
                    <button onClick={() => showDocument(item)}><Search size={15} /> Details</button>
                    <button onClick={() => downloadDocument(item)}><Download size={15} /> Download</button>
                    <button onClick={() => deleteDocument(item)}><Trash2 size={15} /> Delete</button>
                  </div>
                </article>
              ))}
            </div>
          )}
        </section>
      )
    }

    if (view === 'profile') {
      return (
        <section className="workspace-page profile-page">
          <div className="workspace-heading">
            <div>
              <h1>Profile & account</h1>
              <p>Manage your CampusGPT account details.</p>
            </div>
          </div>
          {profileBusy && !account ? <p className="workspace-empty">Loading account…</p> : (
            <div className="profile-forms">
              <form className="settings-card" onSubmit={saveProfile}>
                <h2>Profile</h2>
                <label>
                  Full name
                  <input value={profile.name} maxLength={100} required
                    onChange={(event) => setProfile((current) => ({ ...current, name: event.target.value }))} />
                </label>
                <label>
                  Email address
                  <input type="email" value={profile.email} maxLength={255} required
                    onChange={(event) => setProfile((current) => ({ ...current, email: event.target.value }))} />
                </label>
                <button className="primary-action" disabled={profileBusy}>Save profile</button>
              </form>
              <form className="settings-card" onSubmit={changePassword}>
                <h2>Change password</h2>
                <label>
                  Current password
                  <input type="password" autoComplete="current-password" required
                    value={passwordForm.currentPassword}
                    onChange={(event) => setPasswordForm((current) => ({ ...current, currentPassword: event.target.value }))} />
                </label>
                <label>
                  New password
                  <input type="password" autoComplete="new-password" minLength={8} maxLength={72} required
                    value={passwordForm.newPassword}
                    onChange={(event) => setPasswordForm((current) => ({ ...current, newPassword: event.target.value }))} />
                </label>
                <button className="primary-action" disabled={profileBusy}>Update password</button>
              </form>
              <div className="settings-card account-details">
                <h2>Account details</h2>
                <p><span>Account ID</span><strong>{account?.id ?? '—'}</strong></p>
                <p><span>Created</span><strong>{account?.createdAt ? new Date(account.createdAt).toLocaleString() : '—'}</strong></p>
              </div>
            </div>
          )}
        </section>
      )
    }

    return (
      <section className={`conversation-area ${messages.length || loadingHistory ? 'has-messages' : ''}`}>
        {loadingHistory ? (
          <div className="workspace-empty"><LoaderCircle className="spin" size={22} /> Loading conversation…</div>
        ) : messages.length === 0 ? (
          <div className="welcome-content">
            <div className="welcome-icon"><GraduationCap size={27} /></div>
            <h1>What would you like to learn?</h1>
            <p className="welcome-subtitle">Ask a question or explore your study materials.</p>
            <div className="suggestion-grid">
              {suggestions.map(({ icon: Icon, title, detail }) => (
                <button className="suggestion-card" key={title}
                  onClick={() => setMessage(title === 'Study my documents'
                    ? 'Help me understand my uploaded study materials.'
                    : `${title}: `)}>
                  <span className="suggestion-icon">{createElement(Icon, { size: 18 })}</span>
                  <span className="suggestion-title">{title}</span>
                  <span className="suggestion-detail">{detail}</span>
                </button>
              ))}
            </div>
          </div>
        ) : (
          <div className="message-list">
            {messages.map((item) => (
              <div className={`message-row ${item.role}`} key={item.id}>
                {item.role === 'assistant' && (
                  <div className="assistant-avatar"><GraduationCap size={16} /></div>
                )}
                <div className="message-bubble">
                  <ReactMarkdown remarkPlugins={[remarkGfm]}>
                    {preprocessMarkdown(item.text || '')}
                  </ReactMarkdown>
                </div>
              </div>
            ))}
          </div>
        )}
      </section>
    )
  }

  return (
    <div className={`app-shell ${darkMode ? 'dark-mode' : ''}`}>
      {sidebarOpen && (
        <aside className="sidebar">
          <div className="sidebar-top">
            <button className="brand" onClick={startNewChat} aria-label="CampusGPT home">
              <span className="brand-mark"><GraduationCap size={19} /></span>
              <span>CampusGPT</span>
            </button>
            <button className="icon-button subtle" onClick={() => setSidebarOpen(false)} aria-label="Close sidebar">
              <PanelLeftClose size={19} />
            </button>
          </div>

          <button className="new-chat-button" onClick={startNewChat}>
            <Plus size={17} /><span>New chat</span><span className="shortcut">Ctrl + Shift + O</span>
          </button>

          <div className="side-nav">
            <button className={`nav-item ${view === 'chat' ? 'nav-selected' : ''}`} onClick={() => navigateToView('chat')}>
              <Search size={17} /><span>Chats</span>
            </button>
            <button className={`nav-item ${view === 'documents' ? 'nav-selected' : ''}`} onClick={() => navigateToView('documents')}>
              <FolderOpen size={17} /><span>My documents</span>
            </button>
            <button className={`nav-item ${view === 'subjects' ? 'nav-selected' : ''}`} onClick={() => navigateToView('subjects')}>
              <BookMarked size={17} /><span>My subjects</span>
            </button>
          </div>

          <div className="sidebar-scroll">
            <div className="history-section">
              <div className="section-label">Recent chats</div>
              {chats.length === 0 && <p className="sidebar-empty">{loadingApp ? 'Loading chats…' : 'Your saved chats appear here.'}</p>}
              {chats.map((chat) => (
                <div className={`history-entry ${activeChatId === chat.id ? 'selected' : ''}`} key={chat.id}>
                  {editingChatId === chat.id ? (
                    <form className="rename-chat-form" onSubmit={saveChatTitle}>
                      <input autoFocus value={chatTitle} maxLength={160} onChange={(event) => setChatTitle(event.target.value)} />
                      <button type="submit" aria-label="Save chat name"><Check size={14} /></button>
                      <button type="button" onClick={() => setEditingChatId(null)} aria-label="Cancel rename"><X size={14} /></button>
                    </form>
                  ) : (
                    <>
                      <button className="history-item" onClick={() => openChat(chat)}>
                        <MessageSquare size={15} /><span>{chat.title}</span>
                      </button>
                      <div className="history-actions">
                        <button onClick={(event) => beginRenameChat(event, chat)} aria-label={`Rename ${chat.title}`}><Pencil size={13} /></button>
                        <button onClick={(event) => deleteChat(event, chat)} aria-label={`Delete ${chat.title}`}><Trash2 size={13} /></button>
                      </div>
                    </>
                  )}
                </div>
              ))}
            </div>
          </div>

          <div className="sidebar-bottom">
            <button className="nav-item" onClick={openProfile}><Settings size={17} /><span>Profile & settings</span></button>
            <button className="nav-item" onClick={() => showNotice('CampusGPT support resources will be available soon.')}><CircleHelp size={17} /><span>Help</span></button>
            <button className="profile-row profile-button" onClick={openProfile}>
              <span className="avatar">{currentUser?.name?.slice(0, 2).toUpperCase()}</span>
              <span className="profile-copy"><strong>{currentUser?.name}</strong><span>{currentUser?.email}</span></span>
              <MoreHorizontal size={18} className="profile-more" />
            </button>
          </div>
        </aside>
      )}

      <main className="main-panel">
        <input
          ref={fileInputRef}
          type="file"
          multiple
          hidden
          accept=".pdf,.docx,.pptx,.xlsx,.txt,.md,.jpg,.jpeg,.png"
          onChange={handleFileSelection}
        />
        <header className="topbar">
          <div className="topbar-left">
            {!sidebarOpen && (
              <button className="icon-button" onClick={() => setSidebarOpen(true)} aria-label="Open sidebar"><Menu size={19} /></button>
            )}
            <button className="mobile-brand" onClick={startNewChat}>CampusGPT <ChevronDown size={15} /></button>
          </div>
          <div className="topbar-actions">
            {view === 'chat' && activeChat && <span className="active-chat-title">{activeChat.title}</span>}
            <button className="icon-button theme-toggle" onClick={() => setDarkMode((current) => !current)}
              title={darkMode ? 'Switch to light mode' : 'Switch to dark mode'} aria-label="Toggle dark mode">
              {darkMode ? <Sun size={18} /> : <Moon size={18} />}
            </button>
            <button className="topbar-profile" onClick={openProfile} title="Open profile">
              <span className="avatar small">{currentUser?.name?.slice(0, 2).toUpperCase()}</span><span>Profile</span>
            </button>
            <button className="topbar-profile logout-button" onClick={() => logout()} title="Sign out">
              <LogOut size={15} /><span>Logout</span>
            </button>
          </div>
        </header>

        {error && <div className="app-alert" role="alert"><span>{error}</span><button onClick={() => setError('')} aria-label="Dismiss error"><X size={15} /></button></div>}
        <div className={`main-content ${view === 'chat' ? 'chat-main-content' : ''}`}>
          {renderWorkspace()}
        </div>

        {view === 'chat' && (
          <div className="composer-wrap">
            {selectedDocumentIds.length > 0 && (
              <div className="selected-chat-documents" aria-label="Selected documents">
                <span>Using documents:</span>
                {selectedDocumentIds.map((id) => {
                  const document = selectedChatDocuments.find((item) => String(item.id) === id)
                  return (
                    <span className="selected-chat-document" key={id}>
                      <DocumentTypeIcon fileName={document?.fileName} size={13} />
                      <span className="selected-chat-document-copy">
                        <span>{document?.fileName || `Document ${id}`}</span>
                        <small>{documentTypeLabel(document?.fileName, document?.contentType)}</small>
                      </span>
                      <button
                        type="button"
                        aria-label={`Remove ${document?.fileName || 'selected document'}`}
                        onClick={() => toggleSelectedDocument(id)}
                      ><X size={13} /></button>
                    </span>
                  )
                })}
              </div>
            )}
            <div className="composer">
              <textarea value={message} onChange={(event) => setMessage(event.target.value)}
                onKeyDown={handleKeyDown} placeholder="Message CampusGPT" rows={1}
                aria-label="Message CampusGPT" disabled={busy || loadingHistory} />
              <div className="composer-toolbar">
                <div className="composer-tools">
                  <button className="tool-button" title="Choose existing documents or upload a supported file"
                    onClick={openAttachmentDialog} disabled={uploading || subjects.length === 0}>
                    <Paperclip size={17} /><span>{selectedDocumentIds.length
                      ? `Attach documents (${selectedDocumentIds.length})`
                      : 'Attach document'}</span>
                  </button>
                  <div className="subject-control">
                    <button className="tool-button subject-button" onClick={() => setShowSubjectMenu((current) => !current)}>
                      <BookOpen size={16} /><span>{selectedSubject?.name || 'Select subject'}</span><ChevronDown size={14} />
                    </button>
                    {showSubjectMenu && (
                      <div className="subject-menu">
                        <button onClick={() => selectChatSubject('', true)}>No subject selected</button>
                        {subjects.map((item) => (
                          <button key={item.id} onClick={() => selectChatSubject(String(item.id), true)}>
                            {item.name}
                          </button>
                        ))}
                        {subjects.length === 0 && <button onClick={() => { navigateToView('subjects'); setShowSubjectMenu(false) }}>Create a subject first</button>}
                      </div>
                    )}
                  </div>
                </div>
                <button className={`send-button ${message.trim() ? 'ready' : ''}`}
                  onClick={sendMessage} disabled={!message.trim() || busy || loadingHistory} aria-label="Send message">
                  {busy ? <LoaderCircle className="spin" size={17} /> : <ArrowUp size={18} />}
                </button>
              </div>
              {uploadStatus && <div className="inline-status">{uploadStatus}</div>}
            </div>
            <div className="composer-disclaimer">
              CampusGPT can make mistakes. Check important information against your study materials.
            </div>
          </div>
        )}
      </main>

      {subjectDialog && (
        <div className="dialog-backdrop" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) setSubjectDialog(null)
        }}>
          <form className="dialog-card" role="dialog" aria-modal="true" aria-labelledby="subject-dialog-title" onSubmit={saveSubject}>
            <button type="button" className="dialog-close" onClick={() => setSubjectDialog(null)} aria-label="Close dialog"><X size={18} /></button>
            <h2 id="subject-dialog-title">{subjectDialog.mode === 'edit' ? 'Rename subject' : 'Create a subject'}</h2>
            <label>Subject name<input autoFocus maxLength={120} required value={subjectName} onChange={(event) => setSubjectName(event.target.value)} /></label>
            <label>Description (optional)<textarea maxLength={1000} rows={3} value={subjectDescription} onChange={(event) => setSubjectDescription(event.target.value)} /></label>
            <div className="dialog-actions">
              <button type="button" className="secondary-action" onClick={() => setSubjectDialog(null)}>Cancel</button>
              <button className="primary-action" disabled={busy}>{busy ? 'Saving…' : 'Save subject'}</button>
            </div>
          </form>
        </div>
      )}

      {subjectDetails && (
        <div className="dialog-backdrop" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) setSubjectDetails(null)
        }}>
          <div className="dialog-card" role="dialog" aria-modal="true" aria-labelledby="subject-details-title">
            <button type="button" className="dialog-close" onClick={() => setSubjectDetails(null)} aria-label="Close dialog"><X size={18} /></button>
            {subjectDetails.loading ? <p>Loading subject…</p> : (
              <>
                <h2 id="subject-details-title">{subjectDetails.name}</h2>
                <p className="subject-detail-description">{subjectDetails.description || 'No description provided.'}</p>
                <div className="detail-list">
                  <p><span>Created</span><strong>{new Date(subjectDetails.createdAt).toLocaleString()}</strong></p>
                  <p><span>Last updated</span><strong>{new Date(subjectDetails.updatedAt).toLocaleString()}</strong></p>
                  <p><span>Documents</span><strong>{documents.filter((item) => String(item.subjectId) === String(subjectDetails.id)).length}</strong></p>
                </div>
                <div className="dialog-actions">
                  <button className="secondary-action" onClick={() => {
                    const selectedSubject = subjectDetails
                    setSubjectDetails(null)
                    viewSubjectDocuments(selectedSubject)
                  }}>View documents</button>
                  <button className="primary-action" onClick={() => {
                    setSubjectDetails(null)
                    openSubjectDialog('edit', subjectDetails)
                  }}>Rename subject</button>
                </div>
              </>
            )}
          </div>
        </div>
      )}

      {documentPreview && (
        <div className="dialog-backdrop document-preview-backdrop" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) setDocumentPreview(null)
        }}>
          <div className="dialog-card document-preview-dialog" role="dialog" aria-modal="true" aria-labelledby="document-preview-title">
            <div className="document-preview-header">
              <h2 id="document-preview-title">{documentPreview.fileName}</h2>
              <button type="button" className="dialog-close" onClick={() => setDocumentPreview(null)} aria-label="Close document preview">
                <X size={18} />
              </button>
            </div>
            {documentPreview.loading ? (
              <div className="workspace-empty"><LoaderCircle className="spin" size={22} /> Loading PDF…</div>
            ) : (
              <iframe
                className="document-preview-frame"
                src={documentPreview.url}
                title={`PDF preview: ${documentPreview.fileName}`}
              />
            )}
          </div>
        </div>
      )}

      {documentDetails && (
        <div className="dialog-backdrop" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) setDocumentDetails(null)
        }}>
          <div className="dialog-card" role="dialog" aria-modal="true" aria-labelledby="document-dialog-title">
            <button type="button" className="dialog-close" onClick={() => setDocumentDetails(null)} aria-label="Close dialog"><X size={18} /></button>
            <h2 id="document-dialog-title">Document details</h2>
            {documentDetails.loading ? <p>Loading document…</p> : (
              <div className="detail-list">
                <p><span>File</span><strong>{documentDetails.fileName}</strong></p>
                <p><span>Subject</span><strong>{documentDetails.subjectName}</strong></p>
                <p><span>Type</span><strong>{documentTypeLabel(documentDetails.fileName, documentDetails.contentType)}</strong></p>
                <p><span>Size</span><strong>{(documentDetails.sizeBytes / (1024 * 1024)).toFixed(2)} MB</strong></p>
                <p><span>Uploaded</span><strong>{new Date(documentDetails.uploadedAt).toLocaleString()}</strong></p>
                <p><span>Processing</span><strong>{documentDetails.processingStatus || 'PENDING'}</strong></p>
                {documentDetails.pageCount != null && (
                  <p>
                    <span>{documentDetails.contentType === 'application/pdf' ? 'Pages' : 'Indexed segments'}</span>
                    <strong>{documentDetails.pageCount}</strong>
                  </p>
                )}
                {documentDetails.processingError && (
                  <p><span>Processing error</span><strong>{documentDetails.processingError}</strong></p>
                )}
              </div>
            )}
          </div>
        </div>
      )}

      {attachmentDialogOpen && (
        <div className="dialog-backdrop" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) setAttachmentDialogOpen(false)
        }}>
          <div className="dialog-card attachment-dialog" role="dialog" aria-modal="true" aria-labelledby="attachment-dialog-title">
            <button type="button" className="dialog-close" onClick={() => setAttachmentDialogOpen(false)} aria-label="Close dialog">
              <X size={18} />
            </button>
            <h2 id="attachment-dialog-title">Attach documents</h2>
            <p className="attachment-dialog-description">
              Choose existing documents from {selectedSubject?.name || 'the selected subject'}. Selected documents are used for this chat question.
            </p>
            <div className="attachment-dialog-actions">
              <button
                type="button"
                className="secondary-action"
                onClick={() => fileInputRef.current?.click()}
                disabled={uploading}
              >
                <Plus size={15} /> Upload new document
              </button>
              <span>{selectedDocumentIds.length} selected</span>
            </div>
            {uploadStatus && <p className="inline-status" role="status">{uploadStatus}</p>}
            {loadingAttachmentDocuments ? (
              <p className="workspace-empty attachment-empty">Loading subject documents…</p>
            ) : attachmentDocuments.length === 0 ? (
              <div className="workspace-empty attachment-empty">
                <FolderOpen size={22} />
                <strong>No documents in this subject</strong>
                <span>Upload a supported file here or add one from My Documents.</span>
              </div>
            ) : (
              <div className="attachment-list">
                {attachmentDocuments.map((document) => {
                  const selected = selectedDocumentIds.includes(String(document.id))
                  return (
                    <label className={`attachment-option ${selected ? 'selected' : ''}`} key={document.id}>
                      <input
                        type="checkbox"
                        checked={selected}
                        onChange={() => toggleSelectedDocument(document.id)}
                      />
                      <DocumentTypeIcon fileName={document.fileName} size={17} />
                      <span className="attachment-option-copy">
                        <strong>{document.fileName}</strong>
                        <small>
                          {documentTypeLabel(document.fileName, document.contentType)} · {(document.sizeBytes / (1024 * 1024)).toFixed(2)} MB
                        </small>
                      </span>
                      {selected && <Check size={16} className="attachment-selected-check" />}
                    </label>
                  )
                })}
              </div>
            )}
            <div className="dialog-actions">
              <button type="button" className="secondary-action" onClick={() => setAttachmentDialogOpen(false)}>
                Done
              </button>
            </div>
          </div>
        </div>
      )}

      {notice && <div className="toast-message" role="status"><Check size={16} />{notice}</div>}
    </div>
  )
}

export default App
