import { createBrowserRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";

// Normal URLs (browser history); the server serves index.html for every app path.
const router = createBrowserRouter(routes);

export default function App() {
  return <RouterProvider router={router} />;
}
