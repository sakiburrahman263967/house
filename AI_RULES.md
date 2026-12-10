# AI_RULES.md — My Movie House

## Tech Stack

- **React 18** with **React Router DOM** — frontend UI and routing (routes kept in `src/App.tsx`)
- **Vite 5** — frontend build tool and dev server
- **Tailwind CSS 3** + **PostCSS** + **Autoprefixer** — all styling via Tailwind utility classes
- **TypeScript** — type safety across frontend and backend
- **shadcn/ui** — all UI components (import from shadcn, do not modify component files)
- **lucide-react** — icons
- **hls.js** — HLS video playback on the frontend
- **Express** — backend API server (`backend/server.js`)
- **pnpm** — package manager (uses `pnpm-workspace.yaml` and `pnpm-lock.yaml`)

## Library Usage Rules

- **Styling**: Always use Tailwind CSS classes. Do not write custom CSS files or inline styles unless absolutely necessary.
- **UI Components**: Use shadcn/ui components for all interface elements (buttons, dialogs, inputs, cards, etc.). Import them as prebuilt components; do not edit the shadcn component source files.
- **Icons**: Use `lucide-react` for all icons.
- **Routing**: Use React Router. Keep all route definitions in `src/App.tsx`.
- **Pages**: Place page components in `src/pages/`. Place reusable components in `src/components/`.
- **State Management**: Prefer React hooks (`useState`, `useEffect`, `useContext`). Avoid adding Redux or other external state libraries unless clearly justified.
- **HTTP Requests**: Use native `fetch` on the frontend. Do not add Axios or similar libraries.
- **Video Playback**: Use `hls.js` for HLS streams. Do not add alternative video players.
- **Package Manager**: Use `pnpm` for all dependency management. Do not use `npm` or `yarn` commands in scripts.
- **Backend**: Use Express for the API. Keep backend code in the `backend/` directory. Do not add new backend frameworks.
- **TypeScript**: Use TypeScript for all new files. Do not introduce `.js` files for new code.