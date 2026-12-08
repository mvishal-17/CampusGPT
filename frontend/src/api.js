const configuredApiBaseUrl = (import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080/api')
  .replace(/\/+$/, '')
const API_BASE_URL = /\/api$/i.test(configuredApiBaseUrl)
  ? configuredApiBaseUrl
  : `${configuredApiBaseUrl}/api`

export class ApiError extends Error {
  constructor(message, status, details) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.details = details
  }
}

export const clearAuthentication = () => {
  localStorage.removeItem('campusgpt_token')
  localStorage.removeItem('campusgpt_user')
}

const request = async (path, options = {}) => {
  const headers = new Headers(options.headers || {})
  const token = localStorage.getItem('campusgpt_token')

  if (token) headers.set('Authorization', `Bearer ${token}`)

  const isFormData = options.body instanceof FormData
  if (options.body && !isFormData && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }

  let response
  try {
    response = await fetch(`${API_BASE_URL}${path}`, {
      ...options,
      headers,
    })
  } catch {
    throw new ApiError('Unable to reach CampusGPT. Check your connection and try again.')
  }

  const isPublicAuthRequest = path === '/auth/login' || path === '/users/register'
  if (response.status === 401 && token && !isPublicAuthRequest) {
    clearAuthentication()
    window.dispatchEvent(new Event('campusgpt:unauthorized'))
  }

  if (!response.ok) {
    let payload
    try {
      payload = await response.json()
    } catch {
      payload = null
    }

    const fieldErrors = payload?.errors
      ? Object.values(payload.errors).join(' ')
      : ''
    const message = payload?.message || fieldErrors
      || (response.status === 401
        ? 'Your session has expired. Please sign in again.'
        : response.status === 403
          ? 'You do not have permission to perform this action.'
          : `Request failed (${response.status}).`)
    throw new ApiError(message, response.status, payload)
  }

  if (response.status === 204) return null
  return response
}

const jsonRequest = async (path, method = 'GET', body) => {
  if (body instanceof FormData) {
    const response = await request(path, { method, body })
    return response.json()
  }
  const response = await request(path, {
    method,
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return response.json()
}

export const api = {
  async register(body) {
    return jsonRequest('/users/register', 'POST', body)
  },
  async login(body) {
    return jsonRequest('/auth/login', 'POST', body)
  },
  getProfile: () => jsonRequest('/users/me'),
  updateProfile: (body) => jsonRequest('/users/me', 'PUT', body),
  getAccount: () => jsonRequest('/users/me/account'),
  changePassword: (body) => jsonRequest('/users/me/password', 'PUT', body),

  listSubjects: () => jsonRequest('/subjects'),
  getSubject: (id) => jsonRequest(`/subjects/${id}`),
  createSubject: (body) => jsonRequest('/subjects', 'POST', body),
  updateSubject: (id, body) => jsonRequest(`/subjects/${id}`, 'PUT', body),
  deleteSubject: (id) => request(`/subjects/${id}`, { method: 'DELETE' }),

  listDocuments: (subjectId) => jsonRequest(
    `/documents${subjectId ? `?subjectId=${encodeURIComponent(subjectId)}` : ''}`,
  ),
  getDocument: (id) => jsonRequest(`/documents/${id}`),
  async uploadDocument(subjectId, file) {
    const formData = new FormData()
    formData.append('file', file)
    const response = await request(
      `/documents?subjectId=${encodeURIComponent(subjectId)}`,
      { method: 'POST', body: formData },
    )
    return response.json()
  },
  async downloadDocument(id) {
    const response = await request(`/documents/${id}/download`)
    return response.blob()
  },
  deleteDocument: (id) => request(`/documents/${id}`, { method: 'DELETE' }),

  listChats: () => jsonRequest('/chats'),
  getChat: (id) => jsonRequest(`/chats/${id}`),
  createChat: (body) => jsonRequest('/chats', 'POST', body),
  renameChat: (id, body) => jsonRequest(`/chats/${id}`, 'PATCH', body),
  deleteChat: (id) => request(`/chats/${id}`, { method: 'DELETE' }),

  listMessages: (chatId) => jsonRequest(`/chats/${chatId}/messages`),
  createMessage: (chatId, body) => jsonRequest(`/chats/${chatId}/messages`, 'POST', body),
}

export const getApiBaseUrl = () => API_BASE_URL
