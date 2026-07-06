import { HttpClient } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { tap } from 'rxjs';

export interface CompanyAccess {
  readonly id: string;
  readonly name: string;
}

interface LoginResponse {
  readonly accessToken: string;
  readonly expiresIn: number;
  readonly user: {
    readonly id: string;
    readonly displayName: string;
    readonly email: string;
  };
  readonly companies: readonly CompanyAccess[];
  readonly permissions: readonly string[];
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  readonly authenticated = signal(Boolean(localStorage.getItem('bf_access_token')));
  readonly displayName = signal(localStorage.getItem('bf_display_name') ?? '');
  readonly companyId = signal(localStorage.getItem('bf_company_id'));
  readonly companyName = signal(localStorage.getItem('bf_company_name') ?? '');

  accessToken(): string | null {
    return localStorage.getItem('bf_access_token');
  }

  login(email: string, password: string) {
    return this.http.post<LoginResponse>('/api/v1/auth/login', { email, password }, {
      withCredentials: true
    }).pipe(tap(response => {
      const company = response.companies[0];
      if (!company) {
        throw new Error('ผู้ใช้ไม่มีบริษัทที่สามารถเข้าใช้งานได้');
      }
      localStorage.setItem('bf_access_token', response.accessToken);
      localStorage.setItem('bf_display_name', response.user.displayName);
      localStorage.setItem('bf_company_id', company.id);
      localStorage.setItem('bf_company_name', company.name);
      this.displayName.set(response.user.displayName);
      this.companyId.set(company.id);
      this.companyName.set(company.name);
      this.authenticated.set(true);
    }));
  }

  logout(): void {
    this.http.post<void>('/api/v1/auth/logout', {}, { withCredentials: true }).subscribe();
    localStorage.removeItem('bf_access_token');
    localStorage.removeItem('bf_display_name');
    localStorage.removeItem('bf_company_id');
    localStorage.removeItem('bf_company_name');
    this.authenticated.set(false);
    this.companyId.set(null);
  }
}

