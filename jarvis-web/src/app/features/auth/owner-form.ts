import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { finalize } from 'rxjs';

import { WorkspaceState } from '../../core/services/workspace-state';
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

  constructor() {
    inject(WorkspaceState).showAuthWindow();
  }

  submit(username: string, password: string): void {
    if (this.busy()) return;
    // Password managers may fill inputs without dispatching an input event.
    this.form.setValue({ username, password });
    const credentials = this.form.getRawValue();
    if (!credentials.username.trim() || !credentials.password) {
      this.error.set('Vui lòng nhập đầy đủ tên người dùng và mật khẩu.');
      return;
    }
    if (this.form.invalid) {
      this.error.set('Thông tin nhập vượt quá độ dài cho phép.');
      return;
    }
    if (
      this.setup &&
      (!/^[a-z0-9][a-z0-9._-]{2,63}$/i.test(credentials.username.trim()) ||
        [...credentials.password].length < 12 ||
        new TextEncoder().encode(credentials.password).length > 72)
    ) {
      this.error.set(
        'Dùng tên người dùng 3–64 ký tự (chữ, số, dấu chấm, gạch dưới, gạch ngang) và mật khẩu từ 12 ký tự đến tối đa 72 byte UTF-8.',
      );
      return;
    }

    this.error.set('');
    this.busy.set(true);
    const request = this.setup ? this.auth.setup(credentials) : this.auth.login(credentials);
    request
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => {
          this.busy.set(false);
          this.form.controls.password.reset();
        }),
      )
      .subscribe({
        next: () => void this.router.navigate([this.setup ? '/login' : '/']),
        error: (error: unknown) =>
          this.error.set(
            requestError(
              error,
              this.setup
                ? 'Không thể khởi tạo tài khoản chủ nhân.'
                : 'Thông tin đăng nhập không hợp lệ hoặc máy chủ đang ngoại tuyến.',
            ),
          ),
      });
  }
}
