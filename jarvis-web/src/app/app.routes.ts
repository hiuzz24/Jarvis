import { Routes } from '@angular/router';

import { ownerGuard, publicGuard } from './core/guards/auth-guards';
import { OwnerForm } from './features/auth/owner-form';
import { OwnerLayout } from './layout/owner-layout';

export const routes: Routes = [
  { path: 'setup', component: OwnerForm, canActivate: [publicGuard], data: { setup: true } },
  { path: 'login', component: OwnerForm, canActivate: [publicGuard] },
  {
    path: '',
    component: OwnerLayout,
    canActivate: [ownerGuard],
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./features/dashboard/dashboard').then((m) => m.Dashboard),
      },
      { path: 'chat', pathMatch: 'full', redirectTo: '' },
      {
        path: 'ambient',
        loadComponent: () =>
          import('./features/ambient/ambient').then((m) => m.SentientAmbientComponent),
      },
      { path: 'settings', pathMatch: 'full', redirectTo: 'settings/chung' },
      {
        path: 'settings/:section',
        loadComponent: () => import('./features/settings/settings').then((m) => m.Settings),
      },
      { path: 'devices', pathMatch: 'full', redirectTo: 'settings/thiet-bi' },
      { path: 'tools', pathMatch: 'full', redirectTo: 'settings/quyen' },
      { path: 'history', pathMatch: 'full', redirectTo: '' },
    ],
  },
  { path: '**', redirectTo: '' },
];
