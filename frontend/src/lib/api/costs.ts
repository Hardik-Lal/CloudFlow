import { apiFetch } from "./client";

export type RecommendationType =
  "CPU_RIGHTSIZE" | "MEMORY_RIGHTSIZE" | "PREVIEW_CLEANUP" | "REPLICA_REVIEW";

export type RecommendationStatus = "OPEN" | "ACCEPTED" | "DISMISSED" | "APPLIED" | "RESOLVED";

/** Amounts arrive as JSON numbers (BigDecimal on the server). */
export interface CostItem {
  kind: "ENVIRONMENT" | "PREVIEW";
  environmentId: string | null;
  previewId: string | null;
  label: string;
  replicas: number;
  vcpu: number;
  memoryMb: number;
  storageGb: number;
  cpuCost: number;
  memoryCost: number;
  storageCost: number;
  total: number;
  usage: Record<string, unknown>;
  assumptions: string[];
}

export interface PricingRate {
  id: string;
  provider: string;
  region: string;
  resourceType: "CPU" | "MEMORY" | "STORAGE";
  unit: string;
  currency: string;
  rate: number;
  effectiveFrom: string;
  source: string;
}

export interface CostRecommendation {
  id: string;
  projectId: string;
  environmentId: string | null;
  previewId: string | null;
  type: RecommendationType;
  title: string;
  summary: string;
  evidence: Record<string, unknown>;
  savingsLow: number;
  savingsHigh: number;
  currency: string;
  status: RecommendationStatus;
  explanation: string | null;
  explanationMode: "LLM" | "RULES" | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  reviewNote: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface TrendPoint {
  time: string;
  value: number;
}

export interface EnvironmentTrend {
  environmentId: string;
  label: string;
  allocatedVcpu: number;
  allocatedMemoryMb: number;
  cpuPercentOfCore: TrendPoint[];
  memoryMb: TrendPoint[];
}

export interface ProjectCosts {
  projectId: string;
  currency: string;
  calculatedAt: string | null;
  periodStart: string | null;
  periodEnd: string | null;
  hoursPerMonth: number;
  totalMonthly: number;
  estimateNotice: string;
  items: CostItem[];
  rates: PricingRate[];
  assumptions: string[];
  recommendations: CostRecommendation[];
  trends: EnvironmentTrend[];
}

export interface OrganizationCosts {
  organizationId: string;
  currency: string;
  totalMonthly: number;
  potentialSavingsHigh: number;
  estimateNotice: string;
  projects: {
    projectId: string;
    projectName: string;
    totalMonthly: number;
    calculatedAt: string | null;
    openRecommendations: number;
    potentialSavingsHigh: number;
  }[];
}

export const costsApi = {
  project: (projectId: string) => apiFetch<ProjectCosts>(`/api/v1/projects/${projectId}/costs`),
  recalculate: (projectId: string) =>
    apiFetch<ProjectCosts>(`/api/v1/projects/${projectId}/costs/recalculate`, { method: "POST" }),
  organization: (organizationId: string) =>
    apiFetch<OrganizationCosts>(`/api/v1/organizations/${organizationId}/costs/summary`),
  review: (recommendationId: string, decision: "ACCEPT" | "DISMISS", note?: string) =>
    apiFetch<CostRecommendation>(`/api/v1/cost-recommendations/${recommendationId}/review`, {
      method: "POST",
      body: { decision, note },
    }),
  explain: (recommendationId: string) =>
    apiFetch<CostRecommendation>(`/api/v1/cost-recommendations/${recommendationId}/explain`, {
      method: "POST",
    }),
};
