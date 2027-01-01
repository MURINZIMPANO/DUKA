"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../../lib/auth";
import { Shop, ClientSale, money } from "../../../lib/supabase";
import AdminShell from "../../../components/AdminShell";

export default function CustomerDetailPage({ params }: { params: { id: string } }) {
  const { id } = params;
  const { session, loading, isAdmin, supabase } = useAuth();
  const [sales, setSales] = useState<ClientSale[]>([]);
  const [shops, setShops] = useState<Shop[]>([]);
  const [loadingData, setLoadingData] = useState(true);

  const clientId = Number(id);

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const [{ data: saleRows }, { data: shopRows }] = await Promise.all([
        supabase.from("client_sales").select("*").eq("client_user_id", clientId).order("created_at", { ascending: false }).limit(1000),
        supabase.from("shops").select("id,name,category,district").limit(1000),
      ]);
      setSales((saleRows as ClientSale[]) ?? []);
      setShops((shopRows as Shop[]) ?? []);
      setLoadingData(false);
    })();
  }, [supabase, isAdmin, clientId]);

  const shopMap = useMemo(() => {
    const m = new Map<string, Shop>();
    shops.forEach((s) => m.set(s.id, s));
    return m;
  }, [shops]);

  const totalSpending = useMemo(() => sales.reduce((sum, s) => sum + Number(s.total ?? 0), 0), [sales]);
  const totalOrders = sales.length;
  const uniqueShops = useMemo(() => Array.from(new Set(sales.map((s) => s.shop_name || shopMap.get(s.shop_id)?.name || "—"))], [sales, shopMap]);
  const preferredSectors = useMemo(() => Array.from(new Set(sales.map((s) => shopMap.get(s.shop_id)?.category || "").filter(Boolean))], [sales, shopMap]);

  if (loading) return <main style={{ padding: 40 }}>Loading…</main>;
  if (!session || !isAdmin) return <main style={{ padding: 40 }}><a href="/customers">← Back</a><h1>Admin access required</h1></main>;

  return (
    <AdminShell activeKey="customers">
      <div>
        <a href="/customers" style={{ color: "var(--forest)", textDecoration: "underline" }}>← Back to customers</a>
        <h2 style={{ margin: "14px 0 16px", fontSize: 24 }}>Customer Profile #{clientId}</h2>

        <section className="stat-grid" style={{ marginBottom: 24 }}>
          <div className="card">
            <div className="muted">Total Orders</div>
            <div className="stat-number">{totalOrders}</div>
          </div>
          <div className="card">
            <div className="muted">Total Spending (₣)</div>
            <div className="stat-number">{money(totalSpending)}</div>
          </div>
          <div className="card">
            <div className="muted">Shops Visited</div>
            <div className="stat-number">{uniqueShops.length}</div>
          </div>
          <div className="card">
            <div className="muted">Preferred Sectors</div>
            <div style={{ fontSize: 14, marginTop: 4 }}>{preferredSectors.join(", ") || "—"}</div>
          </div>
        </section>

        <section style={{ marginBottom: 24 }}>
          <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Account Details</h3>
          <div className="card">
            <div style={{ display: "flex", flexWrap: "wrap", gap: 24 }}>
              <div>
                <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>Client ID</div>
                <div style={{ fontWeight: 600 }}>#{clientId}</div>
              </div>
              <div>
                <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>Account Status</div>
                <div style={{ fontWeight: 600, color: "var(--forest)" }}>Active</div>
              </div>
              <div>
                <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>Region/Nationality</div>
                <div style={{ fontWeight: 600 }}>Not tracked</div>
              </div>
            </div>
          </div>
        </section>

        <section>
          <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Order History ({totalOrders})</h3>
          {loadingData ? (
            <p className="muted">Loading…</p>
          ) : sales.length === 0 ? (
            <p className="muted">No orders yet.</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>Order ID</th>
                  <th>Product</th>
                  <th>Shop</th>
                  <th>Qty</th>
                  <th>Total (₣)</th>
                  <th>Payment Status</th>
                  <th>Date</th>
                  <th>Actions</th>
                </tr>
              </thead>
              <tbody>
                {sales.map((s) => (
                  <tr key={s.id}>
                    <td><code style={{ fontSize: 11 }}>{s.id}</code></td>
                    <td>{s.product_name}</td>
                    <td>{s.shop_name || shopMap.get(s.shop_id)?.name || "—"}</td>
                    <td>{s.quantity}</td>
                    <td>{money(s.total)}</td>
                    <td>
                      <span className={`badge ${s.payment_status === "paid" ? "active" : s.payment_status === "pending" ? "pending" : "flagged"}`}>
                        {s.payment_status || "—"}
                      </span>
                    </td>
                    <td>{new Date(s.created_at).toLocaleString()}</td>
                    <td>
                      <a href={`/orders/${encodeURIComponent(s.id)}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                        Details
                      </a>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      </div>
    </AdminShell>
  );
}