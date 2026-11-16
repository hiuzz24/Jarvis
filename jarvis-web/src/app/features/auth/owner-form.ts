import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { finalize } from 'rxjs';

import { AuthService, requestError } from '../../core/services/auth-service';

@Component({
  selector: 'jarvis-owner-form',
  imports: [ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './owner-form.html',
  styleUrl: './owner-form.scss',
})
export class OwnerForm {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);

  readonly setup = inject(ActivatedRoute).snapshot.data['setup'] === true;
  readonly busy = signal(false);
  readonly error = signal('');
  readonly form = inject(FormBuilder).nonNullable.group({
    username: ['', [Validators.required, Validators.maxLength(64)]],
    password: ['', [Validators.required, Validators.maxLength(72)]],
  });

  submit(): void {
    if (this.form.invalid || this.busy()) return;
    const credentials = this.form.getRawValue();
    if (this.setup && (!/^[a-z0-9][a-z0-9._-]{2,63}$/i.test(credentials.username.trim()) ||
        [...credentials.password].length < 12 || new TextEncoder().encode(credentials.password).length > 72)) {
      this.error.set('Use a 3–64 character username and a password of at least 12 characters and at most 72 UTF-8 bytes.');
      return;
    }

    this.error.set('');
    this.busy.set(true);
    const request = this.setup ? this.auth.setup(credentials) : this.auth.login(credentials);
    request.pipe(takeUntilDestroyed(this.destroy), finalize(() => {
      this.busy.set(false);
      this.form.controls.password.reset();
    })).subscribe({
      next: () => void this.router.navigate([this.setup ? '/login' : '/']),
      error: (error: unknown) => this.error.set(requestError(error,
        this.setup ? 'Could not set up the Owner account.' : 'Invalid username or password.')),
    });
  }
}
