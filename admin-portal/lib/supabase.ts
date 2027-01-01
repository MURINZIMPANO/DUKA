import { createClient } from "@supabase/supabase-js";

export const supabaseServer = createClient(
  process.env.NEXT_PUBLIC_SUPABASE_URL!,
  process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY!
);

export type Shop = {
  id: string;
  name: string;
  category: string;
  district: string;
  cover_url: string;
  avg_price: number | string | null;
  sales_velocity: number | string | null;
  product_count: number;
  registered_at: string;
  registered_at_millis?: number;
  rating_average: number | string | null;
  rating_count: number;
  is_flagged: boolean;
  motto?: string;
  details?: string;
  phone?: string;
  owner_user_id?: number;
  created_at?: string;
  updated_at?: string;
  // Optional admin-managed fields (may be absent if migration not applied)
  plan_tier?: string | null;
  billing_status?: string | null;
  plan_expires_at?: string | null;
  country?: string | null;
};

export type ShopProduct = {
  id: number;
  shop_id: string;
  name: string;
  price: number | string | null;
  category: string;
  image_url?: string;
  stock_quantity?: number;
};

export type StoreMember = {
  shop_id: string;
  user_id: number;
  employee_id: number;
  member_role: string;
  role_label?: string;
  display_name: string;
  is_active: boolean;
  joined_at: string;
  member_key?: string;
};

export type ClientSale = {
  id: string;
  shop_id: string;
  shop_name: string;
  product_name: string;
  unit_price: number | string;
  quantity: number;
  total: number | string;
  receipt_number: string;
  client_user_id: number;
  timestamp_millis: number;
  created_at: string;
  category?: string;
  product_id?: number;
  payment_status?: string;
  payment_ref?: string;
  payment_provider?: string;
};

export type PaymentIntent = {
  id: string;
  shop_id: string;
  client_user_id: number;
  product_name: string;
  category: string;
  unit_price: number | string;
  quantity: number;
  total: number | string;
  provider: string;
  status: string;
  provider_ref: string;
  created_at: string;
  updated_at?: string;
};

export type TeamMessage = {
  id: string;
  shop_id: string;
  thread_key: string;
  sender_key: string;
  sender_user_id: number;
  sender_label: string;
  sender_role: string;
  recipient_key: string;
  recipient_user_id: number;
  is_broadcast: boolean;
  text: string;
  attachment_url: string;
  attachment_name: string;
  attachment_type: string;
  timestamp_millis: number;
  read_at?: number | null;
};

export type AdminUser = {
  email: string;
  added_at: string;
};

/** ₣ / ₣₣ / ₣₣₣ rough price-range indicator (mirrors the mobile app). */
export function priceRangeSymbol(avgPrice: number | string | null): string {
  const p = Number(avgPrice ?? 0);
  if (p <= 0) return "";
  if (p < 1000) return "₣";
  if (p < 5000) return "₣₣";
  return "₣₣₣";
}

export function money(n: number | string | null): string {
  const v = Number(n ?? 0);
  return v.toLocaleString("en-US", { minimumFractionDigits: 0, maximumFractionDigits: 0 });
}

export function statusBadgeClass(status: string): string {
  const s = (status || "").toLowerCase();
  if (s === "paid" || s === "active") return "active";
  if (s === "pending" || s === "processing") return "pending";
  if (s === "failed" || s === "cancelled" || s === "refunded") return "flagged";
  return "active";
}