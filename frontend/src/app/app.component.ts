import { CurrencyPipe, DatePipe, DecimalPipe, NgClass } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonModule } from 'primeng/button';
import { TagModule } from 'primeng/tag';
import { AuthService } from './auth.service';

interface NavigationItem {
  readonly key: string;
  readonly icon: string;
  readonly label: string;
  readonly badge?: number;
}

interface Metric {
  readonly label: string;
  readonly value: number;
  readonly delta: number;
  readonly icon: string;
  readonly tone: 'teal' | 'blue' | 'amber' | 'violet';
}

@Component({
  selector: 'bf-root',
  imports: [CurrencyPipe, DatePipe, DecimalPipe, NgClass, FormsModule, ButtonModule, TagModule],
  templateUrl: './app.component.html',
  styleUrl: './app.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AppComponent {
  private readonly http = inject(HttpClient);
  protected readonly auth = inject(AuthService);
  protected readonly sidebarOpen = signal(false);
  protected readonly darkMode = signal(false);
  protected readonly refreshedAt = signal(new Date());
  protected readonly apiError = signal<string | null>(null);
  protected readonly loginError = signal<string | null>(null);
  protected readonly loginLoading = signal(false);
  protected readonly activeModule = signal('dashboard');
  protected readonly dashboard = signal<DashboardResponse | null>(null);
  protected readonly moduleOverview = signal<ModuleOverview | null>(null);
  protected readonly masterRecords = signal<readonly MasterRecord[]>([]);
  protected readonly editorOpen = signal(false);
  protected readonly editorError = signal<string | null>(null);
  protected readonly saving = signal(false);
  protected readonly branches = signal<readonly BranchRecord[]>([]);
  protected readonly customers = signal<readonly MasterRecord[]>([]);
  protected readonly suppliers = signal<readonly MasterRecord[]>([]);
  protected readonly products = signal<readonly MasterRecord[]>([]);
  protected readonly orderEditorOpen = signal(false);
  protected readonly orderMode = signal<'sales' | 'purchases'>('sales');
  protected readonly orderError = signal<string | null>(null);
  protected readonly orderSaving = signal(false);
  protected readonly transitioningOrderId = signal<string | null>(null);
  protected readonly documents = signal<readonly DocumentRecord[]>([]);
  protected readonly documentError = signal<string | null>(null);
  protected readonly documentUploading = signal(false);
  protected readonly ocrJobs = signal<readonly OcrJobRecord[]>([]);
  protected readonly ocrError = signal<string | null>(null);
  protected readonly ocrProcessingId = signal<string | null>(null);
  protected readonly taxReadiness = signal<TaxReadinessResponse | null>(null);
  protected readonly taxFiling = signal<TaxFilingWorkspace | null>(null);
  protected readonly taxExporting = signal<string | null>(null);
  protected readonly taxPeriod = signal(new Date().toISOString().slice(0, 7));
  protected readonly warehouses = signal<readonly WarehouseRecord[]>([]);
  protected readonly inventoryBalances = signal<readonly InventoryBalance[]>([]);
  protected readonly inventoryTransactions = signal<readonly InventoryTransaction[]>([]);
  protected readonly inventoryError = signal<string | null>(null);
  protected readonly inventorySaving = signal(false);
  protected readonly salesInvoices = signal<readonly SalesInvoice[]>([]);
  protected readonly billingError = signal<string | null>(null);
  protected readonly billingSavingId = signal<string | null>(null);
  protected readonly paymentDialogOpen = signal(false);
  protected readonly selectedInvoice = signal<SalesInvoice | null>(null);
  protected readonly accounts = signal<readonly AccountRecord[]>([]);
  protected readonly journals = signal<readonly JournalRecord[]>([]);
  protected readonly ledgerLines = signal<readonly LedgerLineRecord[]>([]);
  protected readonly accountingError = signal<string | null>(null);
  protected readonly purchaseInvoices = signal<readonly PurchaseInvoice[]>([]);
  protected readonly purchaseBillingError = signal<string | null>(null);
  protected readonly purchaseBillingSavingId = signal<string | null>(null);
  protected readonly supplierPaymentDialogOpen = signal(false);
  protected readonly selectedPurchaseInvoice = signal<PurchaseInvoice | null>(null);
  protected readonly reportCatalog = signal<readonly ReportDefinition[]>([]);
  protected readonly reportError = signal<string | null>(null);
  protected readonly downloadingReportCode = signal<string | null>(null);
  protected readonly reportFrom = signal(new Date(new Date().getFullYear(), new Date().getMonth(), 1).toISOString().slice(0, 10));
  protected readonly reportTo = signal(new Date().toISOString().slice(0, 10));
  protected readonly assistantSuggestions = signal<readonly string[]>([]);
  protected readonly assistantMessages = signal<readonly AssistantChatMessage[]>([]);
  protected readonly assistantConversationId = signal<string | null>(null);
  protected readonly assistantQuestion = signal('');
  protected readonly assistantLoading = signal(false);
  protected readonly assistantError = signal<string | null>(null);
  protected readonly timelineEvents = signal<readonly TimelineEvent[]>([]);
  protected readonly timelineError = signal<string | null>(null);
  protected readonly riskCases = signal<readonly RiskCaseRecord[]>([]);
  protected readonly riskError = signal<string | null>(null);
  protected readonly riskScanning = signal(false);
  protected readonly settingsWorkspace = signal<SettingsWorkspace | null>(null);
  protected readonly settingsError = signal<string | null>(null);
  protected readonly settingsSaving = signal(false);
  protected readonly adminRoles = signal<readonly AdminRole[]>([]);
  protected readonly userAdminError = signal<string | null>(null);
  protected readonly userAdminSaving = signal(false);
  protected readonly notifications = signal<readonly NotificationRecord[]>([]);
  protected readonly notificationError = signal<string | null>(null);
  protected readonly notificationGenerating = signal(false);
  protected paymentForm: PaymentForm = this.emptyPaymentForm();
  protected supplierPaymentForm: PaymentForm = this.emptyPaymentForm();
  protected companySettingsForm: CompanySettingsForm = this.emptyCompanySettingsForm();
  protected defaultSettingsForm: DefaultSettingsForm = this.emptyDefaultSettingsForm();
  protected userAdminForm: UserAdminForm = this.emptyUserAdminForm();
  protected editingId: string | null = null;
  protected masterForm: MasterForm = this.emptyMasterForm();
  protected orderForm: OrderForm = this.emptyOrderForm();
  protected documentForm: DocumentForm = this.emptyDocumentForm();
  protected inventoryForm: InventoryMovementForm = this.emptyInventoryMovementForm();
  protected documentUploadFile: File | null = null;
  protected email = 'owner@businessflow.local';
  protected password = 'Admin@123';

  protected readonly navigation: readonly NavigationItem[] = [
    { key: 'dashboard', icon: 'pi-chart-pie', label: 'ภาพรวม' },
    { key: 'sales', icon: 'pi-shopping-cart', label: 'งานขาย' },
    { key: 'purchases', icon: 'pi-receipt', label: 'งานซื้อ', badge: 4 },
    { key: 'inventory', icon: 'pi-box', label: 'สินค้าคงคลัง', badge: 7 },
    { key: 'accounting', icon: 'pi-calculator', label: 'บัญชี' },
    { key: 'tax', icon: 'pi-percentage', label: 'ศูนย์ภาษี', badge: 2 },
    { key: 'documents', icon: 'pi-folder', label: 'เอกสาร' },
    { key: 'reports', icon: 'pi-chart-bar', label: 'รายงาน' },
    { key: 'assistant', icon: 'pi-sparkles', label: 'ผู้ช่วยธุรกิจ' }
  ];
  protected readonly utilityNavigation: readonly NavigationItem[] = [
    { key: 'notifications', icon: 'pi-bell', label: 'แจ้งเตือน' },
    { key: 'settings', icon: 'pi-cog', label: 'ตั้งค่า' },
    { key: 'help', icon: 'pi-question-circle', label: 'ช่วยเหลือ' }
  ];

  protected readonly metrics = signal<readonly Metric[]>([
    { label: 'ยอดขายวันนี้', value: 0, delta: 0, icon: 'pi-wallet', tone: 'teal' },
    { label: 'ยอดขายเดือนนี้', value: 0, delta: 0, icon: 'pi-chart-line', tone: 'blue' },
    { label: 'กำไรขั้นต้น', value: 0, delta: 0, icon: 'pi-arrow-up-right', tone: 'violet' },
    { label: 'ภาษีมูลค่าเพิ่มที่ต้องชำระ', value: 0, delta: 0, icon: 'pi-percentage', tone: 'amber' }
  ]);

  constructor() {
    effect(() => {
      if (this.auth.authenticated()) {
        this.loadDashboard();
      }
    });
  }

  protected toggleTheme(): void {
    this.darkMode.update(value => !value);
    document.documentElement.classList.toggle('dark', this.darkMode());
  }

  protected loadDashboard(): void {
    this.apiError.set(null);
    this.http.get<DashboardResponse>('/api/v1/dashboard').subscribe({
      next: response => {
        this.dashboard.set(response);
        this.refreshedAt.set(new Date(response.refreshedAt));
        this.metrics.set([
          { label: 'ยอดขายวันนี้', value: response.salesToday.value, delta: response.salesToday.comparisonPercent ?? 0, icon: 'pi-wallet', tone: 'teal' },
          { label: 'ยอดขายเดือนนี้', value: response.monthlySales.value, delta: response.monthlySales.comparisonPercent ?? 0, icon: 'pi-chart-line', tone: 'blue' },
          { label: 'กำไรขั้นต้น', value: response.grossProfit.value, delta: response.grossProfit.comparisonPercent ?? 0, icon: 'pi-arrow-up-right', tone: 'violet' },
          { label: 'ภาษีมูลค่าเพิ่มที่ต้องชำระ', value: response.vatPayable.value, delta: response.vatPayable.comparisonPercent ?? 0, icon: 'pi-percentage', tone: 'amber' }
        ]);
      },
      error: () => this.apiError.set(
        'เชื่อมต่อ Backend ไม่สำเร็จ กรุณาตรวจสอบว่า API กำลังทำงาน แล้วกดลองใหม่')
    });
  }

  protected login(): void {
    this.loginError.set(null);
    this.loginLoading.set(true);
    this.auth.login(this.email, this.password).subscribe({
      next: () => this.loginLoading.set(false),
      error: error => {
        this.loginLoading.set(false);
        this.loginError.set(error.error?.detail ?? 'เข้าสู่ระบบไม่สำเร็จ');
      }
    });
  }

  protected selectModule(key: string): void {
    this.activeModule.set(key);
    this.sidebarOpen.set(false);
    this.moduleOverview.set(null);
    this.apiError.set(null);
    if (key === 'dashboard') {
      this.masterRecords.set([]);
      this.loadDashboard();
      return;
    }
    this.http.get<ModuleOverview>(`/api/v1/modules/${key}/overview`).subscribe({
      next: overview => this.moduleOverview.set(overview),
      error: () => this.apiError.set('โหลดข้อมูลโมดูลไม่สำเร็จ')
    });
    this.loadMasterData();
    if (key === 'documents') {
      this.loadDocuments();
      this.loadOcrJobs();
    }
    if (key === 'tax') {
      this.loadTaxReadiness();
      this.loadTaxFiling();
    }
    if (key === 'inventory') {
      this.loadInventoryData();
    }
    if (key === 'sales') {
      this.loadSalesInvoices();
    }
    if (key === 'accounting') {
      this.loadAccountingData();
    }
    if (key === 'purchases') {
      this.loadPurchaseInvoices();
    }
    if (key === 'reports') {
      this.loadReports();
    }
    if (key === 'assistant') {
      this.loadAssistantSuggestions();
      this.loadTimeline();
      this.loadRiskCases();
      if (this.assistantMessages().length === 0) {
        this.askAssistant('สรุปผู้บริหารเดือนนี้');
      }
    }
    if (key === 'settings') {
      this.loadSettingsWorkspace();
      this.loadAdminRoles();
    }
    if (key === 'notifications') {
      this.loadNotifications();
    }
  }

  protected supportsMasterData(): boolean {
    return ['sales', 'purchases', 'inventory'].includes(this.activeModule());
  }

  protected supportsOrderEntry(): boolean {
    return ['sales', 'purchases'].includes(this.activeModule());
  }

  protected trendHeight(value: number): number {
    const points = this.dashboard()?.salesTrend ?? [];
    const max = Math.max(1, ...points.flatMap(point => [point.sales, point.purchases]));
    return Math.max(4, Math.round((value / max) * 100));
  }

  protected healthSeverity(band?: string): 'success' | 'info' | 'warn' | 'danger' {
    return band === 'Excellent' || band === 'Good' ? 'success'
      : band === 'Warning' ? 'warn' : band === 'Critical' ? 'danger' : 'info';
  }

  protected actionIcon(type: string): string {
    return type === 'TAX' ? 'pi-percentage'
      : type === 'DEBT' || type === 'SUPPLIER' ? 'pi-clock'
      : type === 'STOCK' ? 'pi-box'
      : type === 'RISK' ? 'pi-shield'
      : 'pi-check';
  }

  protected masterDataTitle(): string {
    return this.activeModule() === 'sales' ? 'ลูกค้า'
      : this.activeModule() === 'purchases' ? 'ผู้จำหน่าย' : 'สินค้า';
  }

  protected orderTitle(): string {
    return this.orderMode() === 'sales' ? 'คำสั่งขาย' : 'ใบสั่งซื้อ';
  }

  protected counterpartyTitle(): string {
    return this.orderMode() === 'sales' ? 'ลูกค้า' : 'ผู้จำหน่าย';
  }

  protected counterparties(): readonly MasterRecord[] {
    return this.orderMode() === 'sales' ? this.customers() : this.suppliers();
  }

  protected openCreate(): void {
    this.editingId = null;
    this.masterForm = this.emptyMasterForm();
    this.editorError.set(null);
    this.editorOpen.set(true);
  }

  protected openEdit(record: MasterRecord): void {
    this.editingId = record.id;
    this.masterForm = {
      code: record.code ?? record.sku ?? '',
      name: record.name,
      taxId: record.taxId ?? '',
      email: record.email ?? '',
      phone: record.phone ?? '',
      unitCode: record.unitCode ?? 'PCS',
      salePrice: record.salePrice ?? 0,
      standardCost: record.standardCost ?? 0,
      minimumStock: record.minimumStock ?? 0
    };
    this.editorError.set(null);
    this.editorOpen.set(true);
  }

  protected saveMasterData(): void {
    const endpoint = this.masterDataEndpoint();
    if (!endpoint || !this.masterForm.code.trim() || !this.masterForm.name.trim()) {
      this.editorError.set('กรุณากรอกรหัสและชื่อ');
      return;
    }
    const payload = this.activeModule() === 'inventory'
      ? {
          sku: this.masterForm.code, barcode: '', name: this.masterForm.name,
          productType: 'STOCK', unitCode: this.masterForm.unitCode,
          salePrice: Number(this.masterForm.salePrice),
          standardCost: Number(this.masterForm.standardCost),
          minimumStock: Number(this.masterForm.minimumStock),
          trackLot: false, trackExpiry: false
        }
      : {
          code: this.masterForm.code, name: this.masterForm.name, legalName: '',
          partyType: 'JURISTIC', taxId: this.masterForm.taxId,
          taxBranchNumber: '', email: this.masterForm.email, phone: this.masterForm.phone,
          paymentTermsDays: 0
        };
    this.saving.set(true);
    this.editorError.set(null);
    const request = this.editingId
      ? this.http.put(`${endpoint}/${this.editingId}`, payload)
      : this.http.post(endpoint, payload);
    request.subscribe({
      next: () => {
        this.saving.set(false);
        this.editorOpen.set(false);
        this.loadMasterData();
        this.selectModule(this.activeModule());
      },
      error: error => {
        this.saving.set(false);
        this.editorError.set(error.error?.detail ?? 'บันทึกข้อมูลไม่สำเร็จ');
      }
    });
  }

  protected archiveMasterData(record: MasterRecord): void {
    const endpoint = this.masterDataEndpoint();
    if (!endpoint || !confirm(`ยืนยันปิดใช้งาน ${record.name}?`)) {
      return;
    }
    this.http.delete(`${endpoint}/${record.id}`).subscribe({
      next: () => {
        this.loadMasterData();
        this.selectModule(this.activeModule());
      },
      error: error => this.apiError.set(error.error?.detail ?? 'ปิดใช้งานไม่สำเร็จ')
    });
  }

  protected openOrderEditor(): void {
    const mode = this.activeModule() === 'purchases' ? 'purchases' : 'sales';
    this.orderMode.set(mode);
    this.orderForm = this.emptyOrderForm();
    this.orderError.set(null);
    this.orderEditorOpen.set(true);
    this.loadOrderReferences(mode);
  }

  protected addOrderLine(): void {
    this.orderForm.items = [...this.orderForm.items, this.emptyOrderLine()];
  }

  protected removeOrderLine(index: number): void {
    if (this.orderForm.items.length === 1) {
      return;
    }
    this.orderForm.items = this.orderForm.items.filter((_, current) => current !== index);
  }

  protected onProductChanged(line: OrderLineForm): void {
    const product = this.products().find(item => item.id === line.productId);
    if (!product) {
      return;
    }
    line.description = product.name;
    const suggestedPrice = this.orderMode() === 'sales'
      ? Number(product.salePrice ?? 0)
      : Number(product.standardCost ?? 0);
    if (!line.unitPrice || line.unitPrice <= 0) {
      line.unitPrice = suggestedPrice;
    }
  }

  protected orderSubtotal(): number {
    return this.orderForm.items.reduce(
      (sum, item) => sum + (Number(item.quantity) || 0) * (Number(item.unitPrice) || 0), 0);
  }

  protected orderVat(): number {
    return this.orderForm.items.reduce((sum, item) => {
      const subtotal = (Number(item.quantity) || 0) * (Number(item.unitPrice) || 0);
      return sum + subtotal * (Number(item.vatRate) || 0);
    }, 0);
  }

  protected orderTotal(): number {
    return this.orderSubtotal() + this.orderVat();
  }

  protected saveOrder(): void {
    if (!this.orderForm.branchId || !this.orderForm.counterpartyId) {
      this.orderError.set(`กรุณาเลือกสาขาและ${this.counterpartyTitle()}`);
      return;
    }
    const items = this.orderForm.items.map(item => ({
      productId: item.productId || null,
      description: item.description.trim(),
      quantity: Number(item.quantity),
      unitPrice: Number(item.unitPrice),
      vatRate: Number(item.vatRate)
    }));
    if (items.some(item => !item.description || item.quantity <= 0 || item.unitPrice < 0 || item.vatRate < 0)) {
      this.orderError.set('กรุณาตรวจสอบสินค้า จำนวน ราคา และ VAT');
      return;
    }
    const payload = this.orderMode() === 'sales'
      ? {
          branchId: this.orderForm.branchId,
          customerId: this.orderForm.counterpartyId,
          orderDate: this.orderForm.orderDate || null,
          items
        }
      : {
          branchId: this.orderForm.branchId,
          supplierId: this.orderForm.counterpartyId,
          orderDate: this.orderForm.orderDate || null,
          expectedDate: this.orderForm.expectedDate || null,
          items
        };
    const endpoint = this.orderMode() === 'sales' ? '/api/v1/sales/orders' : '/api/v1/purchase/orders';
    this.orderSaving.set(true);
    this.orderError.set(null);
    this.http.post<OrderResponse>(endpoint, payload).subscribe({
      next: response => {
        this.orderSaving.set(false);
        this.orderEditorOpen.set(false);
        this.selectModule(this.orderMode());
        this.apiError.set(`${this.orderTitle()} ${response.number} ถูกสร้างแล้ว`);
      },
      error: error => {
        this.orderSaving.set(false);
        this.orderError.set(error.error?.detail ?? 'สร้างรายการไม่สำเร็จ');
      }
    });
  }

  protected canTransitionOrder(row: Record<string, unknown>): boolean {
    return this.supportsOrderEntry() && row['status'] === 'DRAFT' && typeof row['id'] === 'string';
  }

  protected canCreateInvoiceFromOrder(row: Record<string, unknown>): boolean {
    return this.activeModule() === 'sales'
      && row['status'] === 'CONFIRMED'
      && !row['invoiceId']
      && typeof row['id'] === 'string';
  }

  protected canCreatePurchaseInvoiceFromOrder(row: Record<string, unknown>): boolean {
    return this.activeModule() === 'purchases'
      && row['status'] === 'APPROVED'
      && !row['invoiceId']
      && typeof row['id'] === 'string';
  }

  protected transitionLabel(): string {
    return this.activeModule() === 'sales' ? 'ยืนยัน' : 'อนุมัติ';
  }

  protected transitionOrder(row: Record<string, unknown>): void {
    const id = typeof row['id'] === 'string' ? row['id'] : '';
    if (!id) {
      return;
    }
    const endpoint = this.activeModule() === 'sales'
      ? `/api/v1/sales/orders/${id}/confirm`
      : `/api/v1/purchase/orders/${id}/approve`;
    this.transitioningOrderId.set(id);
    this.http.post<OrderResponse>(endpoint, {}).subscribe({
      next: response => {
        this.transitioningOrderId.set(null);
        this.selectModule(this.activeModule());
        this.apiError.set(`${response.number} เปลี่ยนสถานะเป็น ${response.status} แล้ว`);
      },
      error: error => {
        this.transitioningOrderId.set(null);
        this.apiError.set(error.error?.detail ?? 'เปลี่ยนสถานะเอกสารไม่สำเร็จ');
      }
    });
  }

  protected createInvoiceFromOrder(row: Record<string, unknown>): void {
    const id = typeof row['id'] === 'string' ? row['id'] : '';
    if (!id) {
      return;
    }
    this.billingSavingId.set(id);
    this.http.post<SalesInvoice>(`/api/v1/sales/orders/${id}/invoice`, {
      invoiceDate: new Date().toISOString().slice(0, 10),
      dueDate: new Date().toISOString().slice(0, 10)
    }).subscribe({
      next: invoice => {
        this.billingSavingId.set(null);
        this.selectModule('sales');
        this.apiError.set(`สร้าง Invoice ${invoice.number} แล้ว`);
      },
      error: error => {
        this.billingSavingId.set(null);
        this.billingError.set(error.error?.detail ?? 'สร้าง invoice ไม่สำเร็จ');
      }
    });
  }

  protected issueTaxInvoice(invoice: SalesInvoice): void {
    this.billingSavingId.set(invoice.id);
    this.billingError.set(null);
    this.http.post<TaxInvoiceRecord>(`/api/v1/sales/invoices/${invoice.id}/tax-invoice`, {}).subscribe({
      next: taxInvoice => {
        this.billingSavingId.set(null);
        this.loadSalesInvoices();
        this.selectModule('sales');
        this.apiError.set(`ออกใบกำกับภาษี ${taxInvoice.number} แล้ว`);
      },
      error: error => {
        this.billingSavingId.set(null);
        this.billingError.set(error.error?.detail ?? 'ออกใบกำกับภาษีไม่สำเร็จ');
      }
    });
  }

  protected outstanding(invoice: SalesInvoice): number {
    return Number(invoice.total) - Number(invoice.paidAmount);
  }

  protected openPaymentDialog(invoice: SalesInvoice): void {
    this.selectedInvoice.set(invoice);
    this.paymentForm = this.emptyPaymentForm();
    this.paymentForm.amount = this.outstanding(invoice);
    this.billingError.set(null);
    this.paymentDialogOpen.set(true);
  }

  protected receivePayment(): void {
    const invoice = this.selectedInvoice();
    if (!invoice) {
      return;
    }
    if (Number(this.paymentForm.amount) <= 0 || Number(this.paymentForm.amount) > this.outstanding(invoice)) {
      this.billingError.set('ยอดรับชำระต้องมากกว่า 0 และไม่เกินยอดคงค้าง');
      return;
    }
    this.billingSavingId.set(invoice.id);
    this.billingError.set(null);
    this.http.post<ReceiptRecord>(`/api/v1/sales/invoices/${invoice.id}/payments`, {
      amount: Number(this.paymentForm.amount),
      paymentDate: this.paymentForm.paymentDate,
      method: this.paymentForm.method,
      bankReference: this.paymentForm.bankReference
    }).subscribe({
      next: receipt => {
        this.billingSavingId.set(null);
        this.paymentDialogOpen.set(false);
        this.selectedInvoice.set(null);
        this.loadSalesInvoices();
        this.selectModule('sales');
        this.apiError.set(`รับชำระและออกใบเสร็จ ${receipt.number} แล้ว`);
        this.downloadBlob(`/api/v1/reports/print/receipts/${receipt.id}.pdf`, `${receipt.number}.pdf`,
          () => undefined,
          () => undefined);
      },
      error: error => {
        this.billingSavingId.set(null);
        this.billingError.set(error.error?.detail ?? 'รับชำระไม่สำเร็จ');
      }
    });
  }

  protected createPurchaseInvoiceFromOrder(row: Record<string, unknown>): void {
    const id = typeof row['id'] === 'string' ? row['id'] : '';
    if (!id) {
      return;
    }
    this.purchaseBillingSavingId.set(id);
    this.purchaseBillingError.set(null);
    this.http.post<PurchaseInvoice>(`/api/v1/purchase/orders/${id}/invoice`, {
      invoiceDate: new Date().toISOString().slice(0, 10),
      dueDate: new Date().toISOString().slice(0, 10),
      supplierInvoiceNumber: ''
    }).subscribe({
      next: invoice => {
        this.purchaseBillingSavingId.set(null);
        this.selectModule('purchases');
        this.apiError.set(`สร้าง Purchase Invoice ${invoice.number} แล้ว`);
      },
      error: error => {
        this.purchaseBillingSavingId.set(null);
        this.purchaseBillingError.set(error.error?.detail ?? 'สร้าง purchase invoice ไม่สำเร็จ');
      }
    });
  }

  protected recordPurchaseTaxInvoice(invoice: PurchaseInvoice): void {
    this.purchaseBillingSavingId.set(invoice.id);
    this.purchaseBillingError.set(null);
    this.http.post<TaxInvoiceRecord>(`/api/v1/purchase/invoices/${invoice.id}/tax-invoice`, {}).subscribe({
      next: taxInvoice => {
        this.purchaseBillingSavingId.set(null);
        this.loadPurchaseInvoices();
        this.selectModule('purchases');
        this.apiError.set(`บันทึกใบกำกับภาษีซื้อ ${taxInvoice.number} แล้ว`);
      },
      error: error => {
        this.purchaseBillingSavingId.set(null);
        this.purchaseBillingError.set(error.error?.detail ?? 'บันทึกใบกำกับภาษีซื้อไม่สำเร็จ');
      }
    });
  }

  protected purchaseOutstanding(invoice: PurchaseInvoice): number {
    return Number(invoice.total) - Number(invoice.paidAmount);
  }

  protected openSupplierPaymentDialog(invoice: PurchaseInvoice): void {
    this.selectedPurchaseInvoice.set(invoice);
    this.supplierPaymentForm = this.emptyPaymentForm();
    this.supplierPaymentForm.amount = this.purchaseOutstanding(invoice);
    this.purchaseBillingError.set(null);
    this.supplierPaymentDialogOpen.set(true);
  }

  protected paySupplier(): void {
    const invoice = this.selectedPurchaseInvoice();
    if (!invoice) {
      return;
    }
    if (Number(this.supplierPaymentForm.amount) <= 0
        || Number(this.supplierPaymentForm.amount) > this.purchaseOutstanding(invoice)) {
      this.purchaseBillingError.set('ยอดจ่ายต้องมากกว่า 0 และไม่เกินยอดคงค้าง');
      return;
    }
    this.purchaseBillingSavingId.set(invoice.id);
    this.purchaseBillingError.set(null);
    this.http.post<SupplierPaymentRecord>(`/api/v1/purchase/invoices/${invoice.id}/payments`, {
      amount: Number(this.supplierPaymentForm.amount),
      paymentDate: this.supplierPaymentForm.paymentDate,
      method: this.supplierPaymentForm.method,
      bankReference: this.supplierPaymentForm.bankReference
    }).subscribe({
      next: payment => {
        this.purchaseBillingSavingId.set(null);
        this.supplierPaymentDialogOpen.set(false);
        this.selectedPurchaseInvoice.set(null);
        this.loadPurchaseInvoices();
        this.selectModule('purchases');
        this.apiError.set(`จ่ายเงินผู้จำหน่าย ${payment.number} แล้ว`);
      },
      error: error => {
        this.purchaseBillingSavingId.set(null);
        this.purchaseBillingError.set(error.error?.detail ?? 'จ่ายเงินผู้จำหน่ายไม่สำเร็จ');
      }
    });
  }

  protected downloadReport(report: ReportDefinition): void {
    this.downloadingReportCode.set(report.code);
    this.reportError.set(null);
    const params = `from=${this.reportFrom()}&to=${this.reportTo()}`;
    this.http.get(`/api/v1/reports/${report.code}.csv?${params}`, {
      responseType: 'blob',
      observe: 'response'
    }).subscribe({
      next: response => {
        this.downloadingReportCode.set(null);
        const blob = response.body;
        if (!blob) {
          return;
        }
        const disposition = response.headers.get('content-disposition') ?? '';
        const filename = this.filenameFromDisposition(disposition) ?? `${report.code}.csv`;
        const url = URL.createObjectURL(blob);
        const link = window.document.createElement('a');
        link.href = url;
        link.download = filename;
        link.click();
        URL.revokeObjectURL(url);
      },
      error: error => {
        this.downloadingReportCode.set(null);
        this.reportError.set(error.error?.detail ?? 'ดาวน์โหลดรายงานไม่สำเร็จ');
      }
    });
  }

  protected downloadReportPdf(report: ReportDefinition): void {
    this.downloadingReportCode.set(report.code + ':pdf');
    this.reportError.set(null);
    const params = `from=${this.reportFrom()}&to=${this.reportTo()}`;
    this.downloadBlob(`/api/v1/reports/${report.code}.pdf?${params}`, `${report.code}.pdf`, () => {
      this.downloadingReportCode.set(null);
    }, error => {
      this.downloadingReportCode.set(null);
      this.reportError.set(error.error?.detail ?? 'ดาวน์โหลด PDF ไม่สำเร็จ');
    });
  }

  protected downloadSalesInvoicePdf(invoice: SalesInvoice): void {
    this.downloadBlob(`/api/v1/reports/print/sales-invoices/${invoice.id}.pdf`, `${invoice.number}.pdf`,
      () => undefined,
      error => this.billingError.set(error.error?.detail ?? 'ดาวน์โหลด invoice PDF ไม่สำเร็จ'));
  }

  protected downloadTaxInvoicePdf(taxInvoiceId: string): void {
    this.downloadBlob(`/api/v1/reports/print/tax-invoices/${taxInvoiceId}.pdf`, `tax-invoice-${taxInvoiceId}.pdf`,
      () => undefined,
      error => this.billingError.set(error.error?.detail ?? 'ดาวน์โหลด tax invoice PDF ไม่สำเร็จ'));
  }

  protected askAssistant(question?: string): void {
    const text = (question ?? this.assistantQuestion()).trim();
    if (!text || this.assistantLoading()) {
      return;
    }
    const userMessage: AssistantChatMessage = {
      role: 'USER',
      content: text,
      createdAt: new Date().toISOString()
    };
    this.assistantMessages.update(messages => [...messages, userMessage]);
    this.assistantQuestion.set('');
    this.assistantLoading.set(true);
    this.assistantError.set(null);
    this.http.post<AssistantAnswer>('/api/v1/assistant/chat', {
      conversationId: this.assistantConversationId(),
      question: text
    }).subscribe({
      next: response => {
        this.assistantLoading.set(false);
        this.assistantConversationId.set(response.conversationId);
        this.assistantMessages.update(messages => [...messages, {
          role: 'ASSISTANT',
          content: response.answer,
          intent: response.intent,
          highlights: response.highlights,
          recommendedActions: response.recommendedActions,
          createdAt: response.generatedAt
        }]);
        this.selectModule('assistant');
      },
      error: error => {
        this.assistantLoading.set(false);
        this.assistantMessages.update(messages => messages.filter(message => message !== userMessage));
        this.assistantError.set(error.error?.detail ?? 'ผู้ช่วยธุรกิจตอบคำถามไม่สำเร็จ');
      }
    });
  }

  protected scanRisks(): void {
    this.riskScanning.set(true);
    this.riskError.set(null);
    this.http.post<RiskScanResponse>('/api/v1/risks/scan', {}).subscribe({
      next: response => {
        this.riskScanning.set(false);
        this.loadRiskCases();
        this.apiError.set(`สแกนความเสี่ยงแล้ว: สร้างเคสใหม่ ${response.createdCases} รายการ, เคสเปิด ${response.openCases} รายการ`);
      },
      error: error => {
        this.riskScanning.set(false);
        this.riskError.set(error.error?.detail ?? 'สแกนความเสี่ยงไม่สำเร็จ');
      }
    });
  }

  protected resolveRisk(risk: RiskCaseRecord): void {
    this.riskError.set(null);
    this.http.patch<RiskCaseRecord>(`/api/v1/risks/${risk.id}`, {
      status: 'RESOLVED',
      disposition: 'OWNER_REVIEWED',
      dispositionReason: 'Resolved from BusinessFlow assistant workspace'
    }).subscribe({
      next: () => this.loadRiskCases(),
      error: error => this.riskError.set(error.error?.detail ?? 'อัปเดตเคสความเสี่ยงไม่สำเร็จ')
    });
  }

  protected saveCompanySettings(): void {
    this.settingsSaving.set(true);
    this.settingsError.set(null);
    this.http.put<CompanyProfile>('/api/v1/settings/company', this.companySettingsForm).subscribe({
      next: () => {
        this.settingsSaving.set(false);
        this.loadSettingsWorkspace();
        this.selectModule('settings');
        this.apiError.set('บันทึกข้อมูลบริษัทแล้ว');
      },
      error: error => {
        this.settingsSaving.set(false);
        this.settingsError.set(error.error?.detail ?? 'บันทึกข้อมูลบริษัทไม่สำเร็จ');
      }
    });
  }

  protected saveDefaultSettings(): void {
    this.settingsSaving.set(true);
    this.settingsError.set(null);
    this.http.put<SettingItem>('/api/v1/settings/company/defaults', this.defaultSettingsForm).subscribe({
      next: () => {
        this.settingsSaving.set(false);
        this.loadSettingsWorkspace();
        this.apiError.set('บันทึกค่าเริ่มต้นบริษัทแล้ว');
      },
      error: error => {
        this.settingsSaving.set(false);
        this.settingsError.set(error.error?.detail ?? 'บันทึกค่าเริ่มต้นไม่สำเร็จ');
      }
    });
  }

  protected generateNotifications(): void {
    this.notificationGenerating.set(true);
    this.notificationError.set(null);
    this.http.post<NotificationGenerateResponse>('/api/v1/notifications/generate', {}).subscribe({
      next: response => {
        this.notificationGenerating.set(false);
        this.loadNotifications();
        this.selectModule('notifications');
        this.apiError.set(`สร้างแจ้งเตือนใหม่ ${response.generated} รายการ · ค้างอ่าน ${response.pending} รายการ`);
      },
      error: error => {
        this.notificationGenerating.set(false);
        this.notificationError.set(error.error?.detail ?? 'สร้างแจ้งเตือนไม่สำเร็จ');
      }
    });
  }

  protected markNotificationRead(notification: NotificationRecord): void {
    this.notificationError.set(null);
    this.http.patch<NotificationRecord>(`/api/v1/notifications/${notification.id}/read`, {}).subscribe({
      next: () => this.loadNotifications(),
      error: error => this.notificationError.set(error.error?.detail ?? 'อัปเดตแจ้งเตือนไม่สำเร็จ')
    });
  }

  protected notificationPayload(notification: NotificationRecord, key: string): string {
    try {
      const payload = JSON.parse(notification.payloadJson) as Record<string, unknown>;
      const value = payload[key];
      return value === null || value === undefined ? '-' : String(value);
    } catch {
      return '-';
    }
  }

  protected onDocumentFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.documentUploadFile = input.files?.[0] ?? null;
    if (this.documentUploadFile && !this.documentForm.title) {
      this.documentForm.title = this.documentUploadFile.name;
    }
  }

  protected uploadDocument(): void {
    if (!this.documentUploadFile) {
      this.documentError.set('กรุณาเลือกไฟล์');
      return;
    }
    const formData = new FormData();
    formData.append('file', this.documentUploadFile);
    formData.append('documentType', this.documentForm.documentType);
    formData.append('title', this.documentForm.title || this.documentUploadFile.name);
    formData.append('tags', this.documentForm.tags);
    this.documentUploading.set(true);
    this.documentError.set(null);
    this.http.post<DocumentRecord>('/api/v1/documents', formData).subscribe({
      next: document => {
        this.documentUploading.set(false);
        this.documentUploadFile = null;
        this.documentForm = this.emptyDocumentForm();
        this.loadDocuments();
        this.selectModule('documents');
        this.apiError.set(`อัปโหลดเอกสาร ${document.title} แล้ว`);
      },
      error: error => {
        this.documentUploading.set(false);
        this.documentError.set(error.error?.detail ?? 'อัปโหลดเอกสารไม่สำเร็จ');
      }
    });
  }

  protected downloadDocument(document: DocumentRecord): void {
    this.http.get(`/api/v1/documents/${document.id}/download`, {
      responseType: 'blob',
      observe: 'response'
    }).subscribe({
      next: response => {
        const blob = response.body;
        if (!blob) {
          return;
        }
        const url = URL.createObjectURL(blob);
        const link = window.document.createElement('a');
        link.href = url;
        link.download = document.title;
        link.click();
        URL.revokeObjectURL(url);
      },
      error: error => this.documentError.set(error.error?.detail ?? 'ดาวน์โหลดเอกสารไม่สำเร็จ')
    });
  }

  protected runOcr(job: OcrJobRecord): void {
    this.ocrProcessingId.set(job.id);
    this.ocrError.set(null);
    this.http.post<OcrJobRecord>(`/api/v1/ocr/jobs/${job.id}/extract`, {}).subscribe({
      next: response => {
        this.ocrProcessingId.set(null);
        this.loadOcrJobs();
        this.loadDocuments();
        this.apiError.set(`OCR วิเคราะห์ ${response.title} แล้ว`);
      },
      error: error => {
        this.ocrProcessingId.set(null);
        this.ocrError.set(error.error?.detail ?? 'OCR วิเคราะห์เอกสารไม่สำเร็จ');
      }
    });
  }

  protected approveOcrExpense(job: OcrJobRecord): void {
    this.ocrProcessingId.set(job.id);
    this.ocrError.set(null);
    this.http.post<ExpenseDraftRecord>(`/api/v1/ocr/jobs/${job.id}/approve-expense`, {}).subscribe({
      next: expense => {
        this.ocrProcessingId.set(null);
        this.loadOcrJobs();
        this.selectModule('documents');
        this.apiError.set(`สร้าง expense draft ${expense.number} จาก OCR แล้ว`);
      },
      error: error => {
        this.ocrProcessingId.set(null);
        this.ocrError.set(error.error?.detail ?? 'อนุมัติ OCR เป็น expense ไม่สำเร็จ');
      }
    });
  }

  protected loadTaxReadiness(): void {
    this.http.get<TaxReadinessResponse>(`/api/v1/tax/readiness?period=${this.taxPeriod()}`).subscribe({
      next: response => this.taxReadiness.set(response),
      error: () => this.apiError.set('โหลดข้อมูลความพร้อมภาษีไม่สำเร็จ')
    });
  }

  protected loadTaxFiling(): void {
    this.http.get<TaxFilingWorkspace>(`/api/v1/tax/filings?period=${this.taxPeriod()}`).subscribe({
      next: response => this.taxFiling.set(response),
      error: () => this.apiError.set('โหลด tax filing workspace ไม่สำเร็จ')
    });
  }

  protected reloadTaxCenter(): void {
    this.loadTaxReadiness();
    this.loadTaxFiling();
  }

  protected downloadTaxFiling(formType: string, format: 'csv' | 'pdf'): void {
    const code = `${formType}:${format}`;
    this.taxExporting.set(code);
    this.downloadBlob(`/api/v1/tax/filings/${formType}.${format}?period=${this.taxPeriod()}`, `${formType}-${this.taxPeriod()}.${format}`,
      () => this.taxExporting.set(null),
      error => {
        this.taxExporting.set(null);
        this.apiError.set(error.error?.detail ?? `ดาวน์โหลด ${formType} ${format.toUpperCase()} ไม่สำเร็จ`);
      });
  }

  protected onInventoryProductChanged(): void {
    const product = this.products().find(item => item.id === this.inventoryForm.productId);
    if (product && (!this.inventoryForm.unitCost || this.inventoryForm.unitCost <= 0)) {
      this.inventoryForm.unitCost = Number(product.standardCost ?? 0);
    }
  }

  protected saveInventoryMovement(): void {
    if (!this.inventoryForm.warehouseId || !this.inventoryForm.productId) {
      this.inventoryError.set('กรุณาเลือกคลังและสินค้า');
      return;
    }
    if (Number(this.inventoryForm.quantity) < 0) {
      this.inventoryError.set('จำนวนต้องไม่ติดลบ');
      return;
    }
    this.inventorySaving.set(true);
    this.inventoryError.set(null);
    this.http.post<InventoryTransaction>('/api/v1/inventory/movements', {
      warehouseId: this.inventoryForm.warehouseId,
      productId: this.inventoryForm.productId,
      movementType: this.inventoryForm.movementType,
      quantity: Number(this.inventoryForm.quantity),
      unitCost: this.inventoryForm.unitCost === null || this.inventoryForm.unitCost === undefined
        ? null
        : Number(this.inventoryForm.unitCost),
      lotNumber: this.inventoryForm.lotNumber,
      expirationDate: this.inventoryForm.expirationDate || null
    }).subscribe({
      next: transaction => {
        this.inventorySaving.set(false);
        this.inventoryForm = this.emptyInventoryMovementForm();
        this.loadInventoryData();
        this.selectModule('inventory');
        this.apiError.set(`บันทึก ${transaction.transactionType} สำหรับ ${transaction.sku} แล้ว`);
      },
      error: error => {
        this.inventorySaving.set(false);
        this.inventoryError.set(error.error?.detail ?? 'บันทึก movement ไม่สำเร็จ');
      }
    });
  }

  private loadMasterData(): void {
    const endpoint = this.masterDataEndpoint();
    if (!endpoint) {
      this.masterRecords.set([]);
      return;
    }
    this.http.get<PageResponse<MasterRecord>>(`${endpoint}?size=50`).subscribe({
      next: response => {
        this.masterRecords.set(response.items);
        if (this.activeModule() === 'sales') {
          this.customers.set(response.items);
        } else if (this.activeModule() === 'purchases') {
          this.suppliers.set(response.items);
        } else if (this.activeModule() === 'inventory') {
          this.products.set(response.items);
        }
      },
      error: () => this.apiError.set(`โหลดข้อมูล${this.masterDataTitle()}ไม่สำเร็จ`)
    });
  }

  private loadOrderReferences(mode: 'sales' | 'purchases'): void {
    if (this.branches().length === 0) {
      this.http.get<readonly BranchRecord[]>('/api/v1/branches').subscribe({
        next: branches => {
          this.branches.set(branches);
          if (!this.orderForm.branchId && branches[0]) {
            this.orderForm.branchId = branches[0].id;
          }
        },
        error: () => this.orderError.set('โหลดข้อมูลสาขาไม่สำเร็จ')
      });
    }
    this.http.get<PageResponse<MasterRecord>>('/api/v1/products?size=200').subscribe({
      next: response => this.products.set(response.items),
      error: () => this.orderError.set('โหลดข้อมูลสินค้าไม่สำเร็จ')
    });
    const partyEndpoint = mode === 'sales' ? '/api/v1/customers?size=200' : '/api/v1/suppliers?size=200';
    this.http.get<PageResponse<MasterRecord>>(partyEndpoint).subscribe({
      next: response => mode === 'sales' ? this.customers.set(response.items) : this.suppliers.set(response.items),
      error: () => this.orderError.set(`โหลดข้อมูล${this.counterpartyTitle()}ไม่สำเร็จ`)
    });
  }

  private loadDocuments(): void {
    this.http.get<PageResponse<DocumentRecord>>('/api/v1/documents?size=50').subscribe({
      next: response => this.documents.set(response.items),
      error: () => this.documentError.set('โหลดรายการเอกสารไม่สำเร็จ')
    });
  }

  protected loadOcrJobs(): void {
    this.ocrError.set(null);
    this.http.get<PageResponse<OcrJobRecord>>('/api/v1/ocr/jobs?reviewStatus=ALL&size=50').subscribe({
      next: response => this.ocrJobs.set(response.items),
      error: error => this.ocrError.set(error.error?.detail ?? 'โหลด OCR queue ไม่สำเร็จ')
    });
  }

  private loadInventoryData(): void {
    this.inventoryError.set(null);
    this.http.get<readonly WarehouseRecord[]>('/api/v1/inventory/warehouses').subscribe({
      next: warehouses => {
        this.warehouses.set(warehouses);
        if (!this.inventoryForm.warehouseId && warehouses[0]) {
          this.inventoryForm.warehouseId = warehouses[0].id;
        }
      },
      error: () => this.inventoryError.set('โหลดข้อมูลคลังสินค้าไม่สำเร็จ')
    });
    this.http.get<PageResponse<MasterRecord>>('/api/v1/products?size=200').subscribe({
      next: response => this.products.set(response.items),
      error: () => this.inventoryError.set('โหลดข้อมูลสินค้าไม่สำเร็จ')
    });
    this.http.get<PageResponse<InventoryBalance>>('/api/v1/inventory/balances?size=200').subscribe({
      next: response => this.inventoryBalances.set(response.items),
      error: () => this.inventoryError.set('โหลด stock balance ไม่สำเร็จ')
    });
    this.http.get<PageResponse<InventoryTransaction>>('/api/v1/inventory/transactions?size=20').subscribe({
      next: response => this.inventoryTransactions.set(response.items),
      error: () => this.inventoryError.set('โหลดประวัติ stock movement ไม่สำเร็จ')
    });
  }

  private loadSalesInvoices(): void {
    this.http.get<PageResponse<SalesInvoice>>('/api/v1/sales/invoices?size=50').subscribe({
      next: response => this.salesInvoices.set(response.items),
      error: () => this.billingError.set('โหลดรายการ invoice ไม่สำเร็จ')
    });
  }

  private loadAccountingData(): void {
    this.accountingError.set(null);
    this.http.get<readonly AccountRecord[]>('/api/v1/accounting/accounts').subscribe({
      next: response => this.accounts.set(response),
      error: () => this.accountingError.set('โหลดผังบัญชีไม่สำเร็จ')
    });
    this.http.get<PageResponse<JournalRecord>>('/api/v1/accounting/journals?size=50').subscribe({
      next: response => this.journals.set(response.items),
      error: () => this.accountingError.set('โหลดสมุดรายวันไม่สำเร็จ')
    });
    this.http.get<PageResponse<LedgerLineRecord>>('/api/v1/accounting/ledger?size=100').subscribe({
      next: response => this.ledgerLines.set(response.items),
      error: () => this.accountingError.set('โหลดบัญชีแยกประเภทไม่สำเร็จ')
    });
  }

  private loadPurchaseInvoices(): void {
    this.http.get<PageResponse<PurchaseInvoice>>('/api/v1/purchase/invoices?size=50').subscribe({
      next: response => this.purchaseInvoices.set(response.items),
      error: () => this.purchaseBillingError.set('โหลดรายการ purchase invoice ไม่สำเร็จ')
    });
  }

  private loadReports(): void {
    this.reportError.set(null);
    this.http.get<readonly ReportDefinition[]>('/api/v1/reports').subscribe({
      next: response => this.reportCatalog.set(response),
      error: () => this.reportError.set('โหลดรายการรายงานไม่สำเร็จ')
    });
  }

  private loadAssistantSuggestions(): void {
    this.assistantError.set(null);
    this.http.get<readonly string[]>('/api/v1/assistant/suggestions').subscribe({
      next: response => this.assistantSuggestions.set(response),
      error: () => this.assistantError.set('โหลดคำถามตัวอย่างไม่สำเร็จ')
    });
  }

  protected loadTimeline(): void {
    this.timelineError.set(null);
    this.http.get<PageResponse<TimelineEvent>>('/api/v1/insights/timeline?size=30').subscribe({
      next: response => this.timelineEvents.set(response.items),
      error: () => this.timelineError.set('โหลด Business Timeline ไม่สำเร็จ')
    });
  }

  private loadRiskCases(): void {
    this.riskError.set(null);
    this.http.get<PageResponse<RiskCaseRecord>>('/api/v1/risks?status=OPEN&size=30').subscribe({
      next: response => this.riskCases.set(response.items),
      error: () => this.riskError.set('โหลดรายการความเสี่ยงไม่สำเร็จ')
    });
  }

  protected loadSettingsWorkspace(): void {
    this.settingsError.set(null);
    this.http.get<SettingsWorkspace>('/api/v1/settings/workspace').subscribe({
      next: response => {
        this.settingsWorkspace.set(response);
        this.companySettingsForm = {
          legalName: response.company.legalName,
          displayName: response.company.displayName,
          taxId: response.company.taxId ?? '',
          registrationType: response.company.registrationType,
          timezone: response.company.timezone,
          locale: response.company.locale
        };
        const defaults = response.settings.find(item => item.namespace === 'company' && item.key === 'defaults');
        this.defaultSettingsForm = this.defaultsFromSetting(defaults);
      },
      error: error => this.settingsError.set(error.error?.detail ?? 'โหลด Settings Workspace ไม่สำเร็จ')
    });
  }

  protected loadAdminRoles(): void {
    this.userAdminError.set(null);
    this.http.get<readonly AdminRole[]>('/api/v1/admin/roles').subscribe({
      next: response => {
        this.adminRoles.set(response);
        if (!this.userAdminForm.roleId && response.length > 0) {
          this.userAdminForm = { ...this.userAdminForm, roleId: response[0].id };
        }
      },
      error: error => this.userAdminError.set(error.error?.detail ?? 'โหลด roles ไม่สำเร็จ')
    });
  }

  protected createAdminUser(): void {
    if (!this.userAdminForm.roleId) {
      this.userAdminError.set('กรุณาเลือก role');
      return;
    }
    this.userAdminSaving.set(true);
    this.userAdminError.set(null);
    this.http.post<SettingsUser>('/api/v1/admin/users', {
      email: this.userAdminForm.email,
      displayName: this.userAdminForm.displayName,
      password: this.userAdminForm.password,
      roleId: this.userAdminForm.roleId,
      branchId: this.userAdminForm.branchId || null,
      preferredLocale: this.userAdminForm.preferredLocale
    }).subscribe({
      next: () => {
        this.userAdminSaving.set(false);
        this.userAdminForm = this.emptyUserAdminForm(this.adminRoles()[0]?.id ?? '');
        this.loadSettingsWorkspace();
        this.apiError.set('สร้างผู้ใช้และผูกสิทธิ์แล้ว');
      },
      error: error => {
        this.userAdminSaving.set(false);
        this.userAdminError.set(error.error?.detail ?? 'สร้างผู้ใช้ไม่สำเร็จ');
      }
    });
  }

  protected setMembershipStatus(user: SettingsUser, status: 'ACTIVE' | 'SUSPENDED'): void {
    this.userAdminSaving.set(true);
    this.userAdminError.set(null);
    this.http.patch<SettingsUser>(`/api/v1/admin/memberships/${user.membershipId}`, { status }).subscribe({
      next: () => {
        this.userAdminSaving.set(false);
        this.loadSettingsWorkspace();
        this.apiError.set(status === 'ACTIVE' ? 'เปิดใช้งาน membership แล้ว' : 'ระงับ membership แล้ว');
      },
      error: error => {
        this.userAdminSaving.set(false);
        this.userAdminError.set(error.error?.detail ?? 'อัปเดต membership ไม่สำเร็จ');
      }
    });
  }

  private loadNotifications(): void {
    this.notificationError.set(null);
    this.http.get<PageResponse<NotificationRecord>>('/api/v1/notifications?status=ALL&size=50').subscribe({
      next: response => this.notifications.set(response.items),
      error: error => this.notificationError.set(error.error?.detail ?? 'โหลด Notification Center ไม่สำเร็จ')
    });
  }

  private filenameFromDisposition(disposition: string): string | null {
    const utf8Match = disposition.match(/filename\\*=UTF-8''([^;]+)/i);
    if (utf8Match?.[1]) {
      return decodeURIComponent(utf8Match[1]);
    }
    const match = disposition.match(/filename=\"?([^\";]+)\"?/i);
    return match?.[1] ?? null;
  }

  private downloadBlob(
    url: string,
    fallbackFilename: string,
    onSuccess: () => void,
    onError: (error: { error?: { detail?: string } }) => void
  ): void {
    this.http.get(url, {
      responseType: 'blob',
      observe: 'response'
    }).subscribe({
      next: response => {
        const blob = response.body;
        if (blob) {
          const disposition = response.headers.get('content-disposition') ?? '';
          const filename = this.filenameFromDisposition(disposition) ?? fallbackFilename;
          const objectUrl = URL.createObjectURL(blob);
          const link = window.document.createElement('a');
          link.href = objectUrl;
          link.download = filename;
          link.click();
          URL.revokeObjectURL(objectUrl);
        }
        onSuccess();
      },
      error: error => onError(error)
    });
  }

  private masterDataEndpoint(): string | null {
    return this.activeModule() === 'sales' ? '/api/v1/customers'
      : this.activeModule() === 'purchases' ? '/api/v1/suppliers'
      : this.activeModule() === 'inventory' ? '/api/v1/products' : null;
  }

  private emptyMasterForm(): MasterForm {
    return {
      code: '', name: '', taxId: '', email: '', phone: '', unitCode: 'PCS',
      salePrice: 0, standardCost: 0, minimumStock: 0
    };
  }

  private emptyOrderForm(): OrderForm {
    return {
      branchId: this.branches()[0]?.id ?? '',
      counterpartyId: '',
      orderDate: new Date().toISOString().slice(0, 10),
      expectedDate: '',
      items: [this.emptyOrderLine()]
    };
  }

  private emptyOrderLine(): OrderLineForm {
    return { productId: '', description: '', quantity: 1, unitPrice: 0, vatRate: 0.07 };
  }

  private emptyDocumentForm(): DocumentForm {
    return { documentType: 'RECEIPT', title: '', tags: '' };
  }

  private emptyInventoryMovementForm(): InventoryMovementForm {
    return {
      warehouseId: this.warehouses()[0]?.id ?? '',
      productId: '',
      movementType: 'STOCK_IN',
      quantity: 1,
      unitCost: 0,
      lotNumber: '',
      expirationDate: ''
    };
  }

  private emptyPaymentForm(): PaymentForm {
    return {
      amount: 0,
      paymentDate: new Date().toISOString().slice(0, 10),
      method: 'BANK_TRANSFER',
      bankReference: ''
    };
  }

  private emptyCompanySettingsForm(): CompanySettingsForm {
    return {
      legalName: '',
      displayName: '',
      taxId: '',
      registrationType: 'JURISTIC',
      timezone: 'Asia/Bangkok',
      locale: 'th-TH'
    };
  }

  private emptyDefaultSettingsForm(): DefaultSettingsForm {
    return {
      vatRate: 0.07,
      paymentTermsDays: 30,
      lowStockAlerts: true,
      lineNotifications: false,
      emailNotifications: true
    };
  }

  private emptyUserAdminForm(roleId = ''): UserAdminForm {
    return {
      email: '',
      displayName: '',
      password: '',
      roleId,
      branchId: '',
      preferredLocale: 'th-TH'
    };
  }

  private defaultsFromSetting(setting?: SettingItem): DefaultSettingsForm {
    if (!setting) {
      return this.emptyDefaultSettingsForm();
    }
    try {
      const value = JSON.parse(setting.valueJson) as Partial<DefaultSettingsForm>;
      return {
        vatRate: Number(value.vatRate ?? 0.07),
        paymentTermsDays: Number(value.paymentTermsDays ?? 30),
        lowStockAlerts: Boolean(value.lowStockAlerts ?? true),
        lineNotifications: Boolean(value.lineNotifications ?? false),
        emailNotifications: Boolean(value.emailNotifications ?? true)
      };
    } catch {
      return this.emptyDefaultSettingsForm();
    }
  }
}

interface DashboardMetric {
  readonly key: string;
  readonly value: number;
  readonly comparisonPercent: number | null;
}

interface DashboardResponse {
  readonly companyId: string;
  readonly currency: string;
  readonly refreshedAt: string;
  readonly salesToday: DashboardMetric;
  readonly monthlySales: DashboardMetric;
  readonly grossProfit: DashboardMetric;
  readonly vatPayable: DashboardMetric;
  readonly salesTrend: readonly TrendPoint[];
  readonly businessHealth: BusinessHealth;
  readonly actionItems: readonly ActionItem[];
  readonly cashFlow: CashFlowSummary;
  readonly topProducts: readonly TopEntity[];
  readonly topCustomers: readonly TopEntity[];
}

interface TrendPoint {
  readonly period: string;
  readonly sales: number;
  readonly purchases: number;
}

interface BusinessHealth {
  readonly score: number;
  readonly band: string;
  readonly pillars: readonly HealthPillar[];
}

interface HealthPillar {
  readonly label: string;
  readonly score: number;
  readonly detail: string;
}

interface ActionItem {
  readonly type: string;
  readonly title: string;
  readonly description: string;
  readonly severity: string;
  readonly targetModule: string;
  readonly amount: number;
}

interface CashFlowSummary {
  readonly inflow: number;
  readonly outflow: number;
  readonly net: number;
}

interface TopEntity {
  readonly name: string;
  readonly value: number;
  readonly quantity: number;
}

interface ModuleOverview {
  readonly title: string;
  readonly stats: readonly {
    readonly label: string;
    readonly value: number;
    readonly unit: 'COUNT' | 'MONEY';
  }[];
  readonly columns: readonly { readonly key: string; readonly label: string }[];
  readonly rows: readonly Record<string, unknown>[];
}

interface PageResponse<T> {
  readonly items: readonly T[];
}

interface BranchRecord {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly taxBranchNumber: string;
  readonly headOffice: boolean;
}

interface MasterRecord {
  readonly id: string;
  readonly code?: string;
  readonly sku?: string;
  readonly name: string;
  readonly taxId?: string;
  readonly email?: string;
  readonly phone?: string;
  readonly unitCode?: string;
  readonly salePrice?: number;
  readonly standardCost?: number;
  readonly minimumStock?: number;
}

interface MasterForm {
  code: string;
  name: string;
  taxId: string;
  email: string;
  phone: string;
  unitCode: string;
  salePrice: number;
  standardCost: number;
  minimumStock: number;
}

interface OrderLineForm {
  productId: string;
  description: string;
  quantity: number;
  unitPrice: number;
  vatRate: number;
}

interface OrderForm {
  branchId: string;
  counterpartyId: string;
  orderDate: string;
  expectedDate: string;
  items: OrderLineForm[];
}

interface OrderResponse {
  readonly id: string;
  readonly number: string;
  readonly status: string;
  readonly subtotal: number;
  readonly vatAmount: number;
  readonly total: number;
}

interface DocumentForm {
  documentType: string;
  title: string;
  tags: string;
}

interface DocumentRecord {
  readonly id: string;
  readonly documentType: string;
  readonly title: string;
  readonly status: string;
  readonly tags: readonly string[];
  readonly mediaType: string;
  readonly sizeBytes: number;
  readonly ocrStatus: string;
  readonly ocrJobStatus: string;
  readonly reviewStatus: string;
  readonly createdAt: string;
}

interface OcrJobRecord {
  readonly id: string;
  readonly documentId: string;
  readonly title: string;
  readonly documentType: string;
  readonly providerCode: string;
  readonly status: string;
  readonly classification?: string;
  readonly classificationConfidence?: number;
  readonly extractionJson: string;
  readonly reviewStatus: string;
  readonly fields: readonly OcrFieldRecord[];
  readonly attempts: number;
  readonly createdAt: string;
  readonly completedAt?: string;
}

interface OcrFieldRecord {
  readonly id: string;
  readonly fieldCode: string;
  readonly rawValue?: string;
  readonly normalizedValue?: string;
  readonly confidence: number;
  readonly validationStatus: string;
  readonly reviewerValue?: string;
}

interface ExpenseDraftRecord {
  readonly id: string;
  readonly number: string;
  readonly expenseDate: string;
  readonly subtotal: number;
  readonly vatAmount: number;
  readonly total: number;
  readonly status: string;
}

interface TaxReadinessResponse {
  readonly period: string;
  readonly periodStart: string;
  readonly periodEnd: string;
  readonly outputTax: number;
  readonly inputTax: number;
  readonly vatPayable: number;
  readonly vatCredit: number;
  readonly saleTaxInvoices: number;
  readonly purchaseTaxInvoices: number;
  readonly pendingOcrDocuments: number;
  readonly missingEvidenceTransactions: number;
  readonly readinessScore: number;
  readonly readinessBand: string;
  readonly obligations: readonly {
    readonly formType: string;
    readonly formName: string;
    readonly estimatedDueDate: string;
    readonly estimatedAmount: number;
    readonly legalReferenceUrl?: string;
    readonly ruleSource: string;
  }[];
  readonly disclaimer: string;
}

interface TaxFilingWorkspace {
  readonly period: string;
  readonly periodStart: string;
  readonly periodEnd: string;
  readonly pp30: FilingForm;
  readonly pnd3: FilingForm;
  readonly pnd53: FilingForm;
  readonly saleVatLines: readonly VatLine[];
  readonly purchaseVatLines: readonly VatLine[];
  readonly pnd3Lines: readonly WhtLine[];
  readonly pnd53Lines: readonly WhtLine[];
  readonly disclaimer: string;
}

interface FilingForm {
  readonly formType: string;
  readonly formName: string;
  readonly outputAmount: number;
  readonly inputAmount: number;
  readonly payableAmount: number;
  readonly creditAmount: number;
  readonly lineCount: number;
  readonly dueDate: string;
  readonly status: string;
}

interface VatLine {
  readonly id: string;
  readonly number: string;
  readonly taxInvoiceDate: string;
  readonly direction: string;
  readonly partyName: string;
  readonly taxId: string;
  readonly subtotal: number;
  readonly vatAmount: number;
  readonly total: number;
  readonly status: string;
}

interface WhtLine {
  readonly id: string;
  readonly certificateNumber: string;
  readonly paymentDate: string;
  readonly supplier: string;
  readonly taxId: string;
  readonly incomeCategory: string;
  readonly formType: string;
  readonly conditionCode: string;
  readonly taxableBase: number;
  readonly rate: number;
  readonly taxAmount: number;
  readonly status: string;
}

interface WarehouseRecord {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly branch: string;
  readonly status: string;
}

interface InventoryBalance {
  readonly productId: string;
  readonly sku: string;
  readonly productName: string;
  readonly unitCode: string;
  readonly warehouseId?: string;
  readonly warehouseCode: string;
  readonly warehouseName: string;
  readonly quantityOnHand: number;
  readonly minimumStock: number;
  readonly standardCost: number;
  readonly lowStock: boolean;
}

interface InventoryTransaction {
  readonly id: string;
  readonly transactionType: string;
  readonly occurredAt: string;
  readonly quantity: number;
  readonly unitCost?: number;
  readonly sourceType: string;
  readonly sku: string;
  readonly productName: string;
  readonly warehouseCode: string;
  readonly warehouseName: string;
}

interface InventoryMovementForm {
  warehouseId: string;
  productId: string;
  movementType: 'STOCK_IN' | 'STOCK_OUT' | 'ADJUSTMENT';
  quantity: number;
  unitCost: number;
  lotNumber: string;
  expirationDate: string;
}

interface SalesInvoice {
  readonly id: string;
  readonly number: string;
  readonly customer: string;
  readonly salesOrderNumber?: string;
  readonly invoiceDate: string;
  readonly dueDate: string;
  readonly status: string;
  readonly subtotal: number;
  readonly vatAmount: number;
  readonly total: number;
  readonly paidAmount: number;
  readonly taxInvoiceId?: string;
}

interface TaxInvoiceRecord {
  readonly id: string;
  readonly number: string;
  readonly taxInvoiceDate: string;
  readonly direction: string;
  readonly total: number;
  readonly status: string;
}

interface ReceiptRecord {
  readonly id: string;
  readonly number: string;
  readonly paymentNumber: string;
  readonly customer: string;
  readonly receiptDate: string;
  readonly amount: number;
  readonly method: string;
  readonly status: string;
}

interface PaymentForm {
  amount: number;
  paymentDate: string;
  method: 'CASH' | 'BANK_TRANSFER' | 'CARD' | 'PROMPTPAY' | 'CHEQUE' | 'OTHER';
  bankReference: string;
}

interface PurchaseInvoice {
  readonly id: string;
  readonly number: string;
  readonly supplierInvoiceNumber?: string;
  readonly supplier: string;
  readonly purchaseOrderNumber?: string;
  readonly invoiceDate: string;
  readonly dueDate: string;
  readonly status: string;
  readonly subtotal: number;
  readonly vatAmount: number;
  readonly total: number;
  readonly paidAmount: number;
  readonly taxInvoiceId?: string;
}

interface SupplierPaymentRecord {
  readonly id: string;
  readonly number: string;
  readonly supplier: string;
  readonly paymentDate: string;
  readonly amount: number;
  readonly method: string;
  readonly bankReference?: string;
  readonly status: string;
}

interface ReportDefinition {
  readonly code: string;
  readonly name: string;
  readonly description: string;
  readonly permission: string;
}

interface AssistantAnswer {
  readonly conversationId: string;
  readonly messageId: string;
  readonly intent: string;
  readonly answer: string;
  readonly highlights: readonly string[];
  readonly recommendedActions: readonly string[];
  readonly generatedAt: string;
}

interface AssistantChatMessage {
  readonly role: 'USER' | 'ASSISTANT';
  readonly content: string;
  readonly intent?: string;
  readonly highlights?: readonly string[];
  readonly recommendedActions?: readonly string[];
  readonly createdAt: string;
}

interface TimelineEvent {
  readonly occurredAt: string;
  readonly type: string;
  readonly resourceType: string;
  readonly resourceId: string;
  readonly title: string;
  readonly actorOrParty?: string;
  readonly status: string;
  readonly amount?: number;
  readonly description: string;
}

interface RiskCaseRecord {
  readonly id: string;
  readonly caseNumber: string;
  readonly category: string;
  readonly severity: 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';
  readonly riskScore: number;
  readonly status: string;
  readonly subjectType: string;
  readonly subjectId: string;
  readonly explanation: string;
  readonly evidenceJson: string;
  readonly disposition?: string;
  readonly dispositionReason?: string;
  readonly createdAt: string;
  readonly updatedAt: string;
}

interface RiskScanResponse {
  readonly createdCases: number;
  readonly openCases: number;
  readonly averageScore: number;
}

interface SettingsWorkspace {
  readonly company: CompanyProfile;
  readonly branches: readonly SettingsBranch[];
  readonly users: readonly SettingsUser[];
  readonly settings: readonly SettingItem[];
  readonly auditLogs: readonly AuditRow[];
}

interface CompanyProfile {
  readonly id: string;
  readonly legalName: string;
  readonly displayName: string;
  readonly taxId?: string;
  readonly registrationType: string;
  readonly baseCurrency: string;
  readonly timezone: string;
  readonly locale: string;
  readonly status: string;
  readonly updatedAt: string;
}

interface SettingsBranch {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly taxBranchNumber: string;
  readonly headOffice: boolean;
  readonly addressJson: string;
  readonly updatedAt: string;
}

interface SettingsUser {
  readonly membershipId: string;
  readonly id: string;
  readonly email: string;
  readonly displayName: string;
  readonly status: string;
  readonly membershipStatus: string;
  readonly mfaEnrolled: boolean;
  readonly lastLoginAt?: string;
  readonly roleCode: string;
  readonly roleName: string;
  readonly branchCode?: string;
}

interface AdminRole {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly systemRole: boolean;
  readonly permissionCount: number;
}

interface SettingItem {
  readonly id: string;
  readonly namespace: string;
  readonly key: string;
  readonly valueJson: string;
  readonly version: number;
  readonly updatedAt: string;
}

interface AuditRow {
  readonly id: string;
  readonly occurredAt: string;
  readonly action: string;
  readonly resourceType: string;
  readonly resourceId?: string;
  readonly actor: string;
}

interface CompanySettingsForm {
  legalName: string;
  displayName: string;
  taxId: string;
  registrationType: string;
  timezone: string;
  locale: string;
}

interface DefaultSettingsForm {
  vatRate: number;
  paymentTermsDays: number;
  lowStockAlerts: boolean;
  lineNotifications: boolean;
  emailNotifications: boolean;
}

interface UserAdminForm {
  email: string;
  displayName: string;
  password: string;
  roleId: string;
  branchId: string;
  preferredLocale: string;
}

interface NotificationRecord {
  readonly id: string;
  readonly channel: string;
  readonly templateCode: string;
  readonly deduplicationKey: string;
  readonly payloadJson: string;
  readonly status: string;
  readonly scheduledAt: string;
  readonly sentAt?: string;
  readonly attempts: number;
  readonly lastError?: string;
  readonly createdAt: string;
}

interface NotificationGenerateResponse {
  readonly generated: number;
  readonly pending: number;
}

interface AccountRecord {
  readonly id: string;
  readonly code: string;
  readonly nameTh: string;
  readonly nameEn?: string;
  readonly accountType: string;
  readonly normalBalance: string;
  readonly active: boolean;
}

interface JournalRecord {
  readonly id: string;
  readonly number: string;
  readonly postingDate: string;
  readonly description: string;
  readonly status: string;
  readonly sourceType?: string;
  readonly debit: number;
  readonly credit: number;
}

interface LedgerLineRecord {
  readonly postingDate: string;
  readonly journalNumber: string;
  readonly lineNumber: number;
  readonly accountCode: string;
  readonly accountName: string;
  readonly description: string;
  readonly debit: number;
  readonly credit: number;
  readonly partyType?: string;
  readonly sourceType?: string;
}
