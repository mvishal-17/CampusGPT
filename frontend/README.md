# CampusGPT frontend

The React/Vite client connects to the Spring Boot API. Configure
`VITE_API_BASE_URL` to the backend API root (defaults to
`http://localhost:8080/api`); see `.env.example`.

## Run locally

1. Configure the backend environment and start Spring Boot.
2. Copy `.env.example` to `.env` if the default API URL is not correct.
3. Run `npm install`.
4. Run `npm run dev` and open the local URL printed by Vite.

## Notes

- React + Vite + JavaScript
- ESLint configured
- Lucide icons
- Responsive sidebar and chat layout
- JWT-authenticated profile, subject, document, chat, and message APIs
- PDF upload/download and message persistence are connected
- AI responses are not generated in this phase
