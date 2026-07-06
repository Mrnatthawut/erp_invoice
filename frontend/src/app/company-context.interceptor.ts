import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { AuthService } from './auth.service';

export const companyContextInterceptor: HttpInterceptorFn = (request, next) => {
  const auth = inject(AuthService);
  if (!request.url.startsWith('/api/v1/')) {
    return next(request);
  }
  const headers: Record<string, string> = {};
  const token = auth.accessToken();
  const companyId = auth.companyId();
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }
  if (companyId && !request.url.startsWith('/api/v1/auth/')) {
    headers['X-Company-Id'] = companyId;
  }
  return next(request.clone({ setHeaders: headers }));
};
