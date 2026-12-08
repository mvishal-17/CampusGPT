import { useState } from 'react'
import { GraduationCap, Mail, Lock, User, ArrowRight } from 'lucide-react'
import { api } from './api'
import './AuthScreen.css'

function AuthScreen({ onAuthenticated, notice = '' }) {

  const [isLogin, setIsLogin] = useState(true)
  const [name, setName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  const handleSubmit = async (event) => {

    event.preventDefault()
    setError('')
    setLoading(true)

    try {

      if (!isLogin) await api.register({ name, email, password })

      const data = await api.login({ email, password })

      localStorage.setItem('campusgpt_token', data.token)
      localStorage.setItem(
        'campusgpt_user',
        JSON.stringify({
          id: data.userId,
          name: data.name,
          email: data.email
        })
      )

      onAuthenticated(data)

    } catch (err) {

      setError(err.message || 'Something went wrong')

    } finally {

      setLoading(false)
      setPassword('')

    }
  }

  return (
    <div className="auth-page">

      <div className="auth-card">

        <div className="auth-brand">
          <span className="auth-logo">
            <GraduationCap size={25} />
          </span>

          <span>CampusGPT</span>
        </div>

        <div className="auth-heading">

          <h1>
            {isLogin ? 'Welcome back' : 'Create your account'}
          </h1>

          <p>
            {isLogin
              ? 'Continue your learning journey with CampusGPT.'
              : 'Get started with your personal academic assistant.'}
          </p>

        </div>

        {notice && <div className="auth-notice" role="status">{notice}</div>}

        <form onSubmit={handleSubmit}>

          {!isLogin && (
            <div className="auth-input">

              <User size={18} />

              <input
                type="text"
                placeholder="Full name"
                value={name}
                onChange={(e) => setName(e.target.value)}
                required
              />

            </div>
          )}

          <div className="auth-input">

            <Mail size={18} />

            <input
              type="email"
              placeholder="Email address"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              required
            />

          </div>

          <div className="auth-input">

            <Lock size={18} />

            <input
              type="password"
              placeholder="Password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              maxLength={72}
              minLength={8}
              required
            />

          </div>

          {error && (
            <div className="auth-error">
              {error}
            </div>
          )}

          <button
            className="auth-submit"
            type="submit"
            disabled={loading}
          >

            {loading
              ? 'Please wait...'
              : isLogin
                ? 'Sign in'
                : 'Create account'}

            {!loading && <ArrowRight size={18} />}

          </button>

        </form>

        <div className="auth-switch">

          {isLogin
            ? "Don't have an account?"
            : 'Already have an account?'}

          <button
            type="button"
            onClick={() => {
              setIsLogin(!isLogin)
              setError('')
            }}
          >

            {isLogin ? 'Sign up' : 'Sign in'}

          </button>

        </div>

        <div className="auth-footer">
          Your academic journey starts here.
        </div>

      </div>

    </div>
  )
}

export default AuthScreen