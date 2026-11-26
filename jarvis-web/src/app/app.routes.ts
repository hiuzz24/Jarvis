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
      { path: '', pathMatch: 'full', loadComponent: () => import('./features/dashboard/dashboard').then((m) => m.Dashboard) },
      { path: 'chat', loadComponent: () => import('./features/chat/chat').then((m) => m.Chat) },
      { path: 'ambient', loadComponent: () => import('./features/ambient/ambient').then((m) => m.SentientAmbientComponent) },
      { path: 'settings', loadComponent: () => import('./features/settings/settings').then((m) => m.Settings) },
      { path: 'devices', loadComponent: () => import('./features/devices/devices').then((m) => m.Devices) },
      { path: 'tools', redirectTo: 'settings' },
      { path: 'history', redirectTo: '' },
    ],
  },
  { path: '**', redirectTo: '' },
];
