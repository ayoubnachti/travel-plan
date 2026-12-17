# TravelPlan Admin

Angular admin dashboard for the Travel-Plan project.

## Requirements

- Node.js `^22.22.3 || ^26.0.0`
- npm 11.21.3

## Installation

Install dependencies:

```bash
npm ci
```

## Commands

| Command                     | Description                  |
| --------------------------- | ---------------------------- |
| `npm start`                 | Start the development server |
| `npm run lint`              | Run lint checks              |
| `npm run format:check`      | Check code formatting        |
| `npm test -- --watch=false` | Run unit tests with coverage |
| `npm run build`             | Build the application        |

The development server is available at `http://localhost:4200/`.

## Admin features

- `/users` provides user search, role filtering, pagination, account CRUD, and travel-manager reassignment when deletion conflicts with assigned travels.
- `/travelers` provides travel selection, traveler listing and capacity, adding TRAVELER accounts to a travel, and confirmed traveler removal.
- Search on `/users` is performed in the browser against the currently loaded page because the users API exposes no search parameter.
