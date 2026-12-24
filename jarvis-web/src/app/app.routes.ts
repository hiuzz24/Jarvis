import { Routes } from '@angular/router';

import { ownerGuard, publicGuard } from './core/guards/auth-guards';
const loadOwnerForm = () => import('./features/auth/owner-form').then((m) => m.OwnerForm);

export const routes: Routes = [
  { path: 'setup', loadComponent: loadOwnerForm, canActivate: [publicGuard], data: { setup: true } },
  { path: 'login', loadComponent: loadOwnerForm, canActivate: [publicGuard] },
  {
    path: 'overlay',
    loadComponent: () =>
      import('./features/skydive/universal-overlay').then((m) => m.UniversalOverlayComponent),
  },
  {
    path: 'tray-popover',
    loadComponent: () =>
      import('./features/skydive/tray-popover').then((m) => m.TrayPopoverComponent),
  },
  {
    path: '',
    canActivate: [ownerGuard],
    loadComponent: () =>
      import('./features/skydive/skydive-dock').then((m) => m.SkydiveDockComponent),
  },
  // Legacy settings/history/chat routes collapse to the Pure Orb dock.
  { path: 'chat', pathMatch: 'full', redirectTo: '' },
  { path: 'ambient', pathMatch: 'full', redirectTo: '' },
  { path: 'settings', pathMatch: 'full', redirectTo: '' },
  { path: 'settings/:section', redirectTo: '' },
  { path: 'devices', pathMatch: 'full', redirectTo: '' },
  { path: 'tools', pathMatch: 'full', redirectTo: '' },
  { path: 'history', pathMatch: 'full', redirectTo: '' },
  { path: '**', redirectTo: '' },
];
