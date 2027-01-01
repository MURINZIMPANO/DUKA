"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../lib/auth";
import { Shop, ClientSale, PaymentIntent, money } from "../../lib/supabase";
import AdminShell from "../../components/AdminShell";

export default function OrdersPage() {
  const { session, loading, isAdmin, supabase } = useAuth();
  const [clientSales, setClientSales] = useState<ClientSale[]>([]);
  const [paymentIntents, setPaymentIntents] = useState<PaymentIntent[]>([]);
  const [shops, setShops] = useState<Shop[]>([]);
  const [loadingData, setLoadingData] = useState(true);
  const [search, setSearch] = useState("");
  const [filterStatus, setFilterStatus] = useState("");
  const [filterShop, setFilterShop] = useState("");

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const [{ data: saleRows }, { data: intentRows }, { data: shopRows }] = await Promise.all([
        supabase.from("client_sales").select("*").order("created_at", { ascending: false }).limit(1000),
        supabase.from("payment_intents").select("*").order("created_at", { ascending: false }).limit(1000),
        supabase.from("shops").select("id,name,category,district").limit(1000),
      ]);
      setClientSales((saleRows as ClientSale[]) ?? []);
      setPaymentIntents((intentRows as PaymentIntent[]) ?? []);
      setShops((shopRows as Shop[]) ?? []);
      setLoadingData(false);
    })();
  }, [supabase, isAdmin]);

  const shopMap = useMemo(() => {
    const m = new Map<string, Shop>();
    shops.forEach((s) => m.set(s.id, s));
    return m;
  }, [shops]);

  const filteredSales = useMemo(() => {
    const q = search.trim().toLowerCase();
    let result = clientSales as ClientSale[];
    if (filterShop && filterShop !== "") result = result.filter((s) => s.shop_id === filterShop);
    if (filterStatus) {
      result = result.filter((s) => s.payment_status === filterStatus);
    }
    if (q) {
      result = result.filter(
        (s) =>
          s.id.toLowerCase().includes(q) ||
          s.shop_name.toLowerCase().includes(q) ||
          s.product_name.toLowerCase().includes(q) ||
          (shopMap.get(s.shop_id)?.name || "").toLowerCase().includes(q)
      );
    }
    return result;
  }, [clientSales, search, filterShop, filterStatus, shopMap]);

  const filteredIntents = useMemo(() => {
    const q = search.trim().toLowerCase();
    let result = paymentIntents as PaymentIntent[];
    if (filterShop && filterShop !== "") result = result.filter((s) => s.shop_id === filterShop);
    if (filterStatus) {
      result = result.filter((s) => s.status === filterStatus);
    }
    if (q) {
      result = result.filter(
        (s) =>
          s.id.toLowerCase().includes(q) ||
          s.product_name.toLowerCase().includes(q) ||
          (shopMap.get(s.shop_id)?.name || "").toLowerCase().includes(q)
      );
    }
    return result;
  }, [paymentIntents, search, filterShop, filterStatus, shopMap]);

  const pendingCount = filteredIntents.filter((s) => s.status === "pending").length;
  const paidCount = filteredIntents.filter((s) => s.status === "paid").length;
  const failedCount = filteredIntents.filter((s) => s.status === "failed").length;

  if (loading) return <main style={{ padding: 40 }}>Loading…</main>;
  if (!session || !isAdmin) return <main style={{ padding: 40 }}><a href="/">← Back</a><h1>Admin access required</h1></main>;

  return (
    <AdminShell activeKey="orders">
      <div>
        <h2 style={{ margin: "0 0 16px", fontSize: 24 }}>Orders & Payments</h2>
        <p className="muted" style={{ marginBottom: 16 }}>
          Real payment statuses ({{pendingCount}} pending, {{paidCount}} paid, {{failedCount}} failed) linked to actual provider transaction references. No mock statuses.
        </p>

        <div style={{ display: "flex", gap: 8, flexWrap: "wrap", marginBottom: 20 }}>
          <select className="input" style={{ minWidth: 160 }} value={filterShop} onChange={(e) => setFilterShop(e.target.value)}>
            <option value="">All shops</option>
            {Array.from(new Set(shops.map((s) => s.name))].map((name) => (
              <option key={name} value={name}>{name}</option>
            ))}
          </select>
          <select className="input" style={{ minWidth: 140 }} value={filterStatus} onChange={(e) => setFilterStatus(e.target.value)}>
            <option value="">All statuses</option>
            <option value="pending">Pending</option>
            <option value="paid">Paid</option>
            <option value="processing">Processing</option>
            <option value="failed">Failed</option>
            <option value="refunded">Refunded</option>
          </select>
        </div>

        {/* Payment Intents (created orders) */}
        <section style={{ marginBottom: 24 }}>
          <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Payment Intents (pending orders)</h3>
          {loadingData ? (
            <p className="muted">Loading…</p>
          ) : filteredIntents.length === 0 ? (
            <p className="muted">No payment intents yet.</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>Intent ID</th>
                  <th>Product</th>
                  <th>Shop</th>
                  <th>Qty</th>
                  <th>Amount (₣)</th>
                  <th>Provider</th>
                  <th>Ref</th>
                  <th>Status</th>
                </tr>
              </thead>
              <tbody>
                {filteredIntents.map((s) => (
                  <tr key={s.id}>
                    <td>
                      <code style={{ fontSize: 11 }}>{s.id}</code>
                    </td>
                    <td>{s.product_name}</td>
                    <td>{shopMap.get(s.shop_id)?.name || "—"}</td>
                    <td>{s.quantity}</td>
                    <td>{money(s.total)}</td>
                    <td>{s.provider || "mobile_money"}</td>
                    <td style={{ fontFamily: "monospace" }}>{s.provider_ref || "—"}</td>
                    <td>
                      <span className={`badge ${statusBadgeClass(s.status)}`}>
                        {s.status}
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>

        {/* Client Sales (confirmed paid orders) */}
        <section style={{ marginBottom: 24 }}>
          <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Confirmed Paid Orders ({totalOrders})</h3>
          <p className="muted">
            {totalOrders} total orders from client purchases marked as paid server-side.
          </p>
          {loadingData ? (
            <p className="muted">Loading…</p>
          ) : filteredSales.length === 0 ? (
            <p className="muted">No confirmed paid orders yet.</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>Order ID</th>
                  <th>Product</th>
                  <th>Shop</th>
                  <th>Qty</th>
                  <th>Total (₣)</th>
                  <th>Payment Ref</th>
                  <th>Date</th>
                  <th>Status</th>
                </tr>
              </thead>
              <tbody>
                {filteredSales.map((s) => {
                  const shop = shopMap.get(s.shop_id);
                  return (
                    <tr key={s.id}>
                      <td>
                        <code style={{ fontSize: 11 }}>{s.id}</code>
                      </td>
                      <td>{s.product_name}</td>
                      <td>{shop?.name || "—"}</td>
                      <td>{s.quantity}</td>
                      <td>{money(s.total)}</td>
                      <td style={{ fontFamily: "monospace" }}>{s.payment_ref || "—"}</td>
                      <td>{new Date(s.created_at).toLocaleString()}</td>
                      <td>
                        <span className={`badge ${s.payment_status === "paid" ? "active" : s.payment_status === "pending" ? "pending" : "flagged"}`}>
                          {s.payment_status || "—"}
                        </span>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          )}
        </section>
      </div>
    </AdminShell>
  );
}