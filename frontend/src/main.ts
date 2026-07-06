import { bootstrapApplication } from '@angular/platform-browser';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideAnimationsAsync } from '@angular/platform-browser/animations/async';
import { provideRouter } from '@angular/router';
import { providePrimeNG } from 'primeng/config';
import Aura from '@primeuix/themes/aura';
import { AppComponent } from './app/app.component';
import { companyContextInterceptor } from './app/company-context.interceptor';

bootstrapApplication(AppComponent, {
  providers: [
    provideAnimationsAsync(),
    provideHttpClient(withInterceptors([companyContextInterceptor])),
    provideRouter([]),
    providePrimeNG({
      theme: { preset: Aura, options: { darkModeSelector: '.dark' } },
      ripple: true
    })
  ]
}).catch(error => console.error(error));
