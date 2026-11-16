import { provideHttpClient } from '@angular/common/http';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';

import { routes } from './app/app.routes';
import { AppShell } from './app/layout/app-shell';

bootstrapApplication(AppShell, {
  providers: [provideRouter(routes), provideHttpClient()],
}).catch((error: unknown) => console.error(error));
