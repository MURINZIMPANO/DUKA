"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../lib/auth";
import { Shop, ClientSale, money } from "../../lib/supabase";
import AdminShell from "../../components/AdminShell";

type ClientProfile = {
  clientUserId: number;
  shops: string[];
  lastSeen: string;
  orders: number;
  totalSpending: number;
  preferredSectors: string[];
  statuses: string[];
};

export default function CustomersPage() {
  const { session, loading, isAdmin, supabase } = useAuth();
  const [sales, setSales] = useState<ClientSale[]>([]);
  const [shops, setShops] = useState<Shop[]>([]);
  const [loadingData, setLoadingData] = useState(true);
  const [search, setSearch] = useState("");
  const [filterShop, setFilterShop] = useState("");

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const [{ data: saleRows }, { data: shopRows }] = await Promise.all([
        supabase.from("client_sales").select("*").order("created_at", { ascending: false }).limit(1000),
        supabase.from("shops").select("id,name,category,district").limit(1000),
      ]);
      setSales((saleRows as ClientSale[]) ?? []);
      setShops((shopRows as Shop[]) ?? []);
      setLoadingData(false);
    })();
  }, [supabase, isAdmin]);

  const shopMap = useMemo(() => {
    const m = new Map<string, Shop>();
    shops.forEach((s) => m.set(s.id, s));
    return m;
  }, [shops]);

  const customers = useMemo<ClientProfile[]>(() => {
    const m = new Map<number, ClientProfile>();
    sales.forEach((row) => {
      const id = Number(row.client_user_id ?? 0);
      if (!id) return;
      const existing = m.get(id);
      const shopName = row.shop_name || shopMap.get(row.shop_id)?.name || "—";
      const shopCategory = shopMap.get(row.shop_id)?.category || "";
      if (existing) {
        existing.orders += 1;
        existing.totalSpending += Number(row.total ?? 0);
        if (shopName && !existing.shops.includes(shopName)) existing.shops.push(shopName);
        if (shopCategory && !existing.preferredSectors.includes(shopCategory)) existing.preferredSectors.push(shopCategory);
        if (row.created_at && new Date(row.created_at).getTime() > new Date(existing.lastSeen).getTime()) existing.lastSeen = row.created_at;
        if (row.payment_status) existing.statuses.push(row.payment_status);
      } else {
        m.set(id, {
          clientUserId: id,
          shops: shopName ? [shopName] : [],
          lastSeen: row.created_at,
          orders: 1,
          totalSpending: Number(row.total ?? 0),
          preferredSectors: shopCategory ? [shopCategory] : [],
          statuses: row.payment_status ? [row.payment_status] : [],
        });
      }
    });
    return [...m.values()].sort((a, b) => b.totalSpending - a.totalSpending);
  }, [sales, shopMap]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    let result = customers;
    if (filterShop) result = result.filter((c) => c.shops.includes(filterShop));
    if (q) {
      result = result.filter(
        (c) =>
          String(c.clientUserId).includes(q) ||
          c.shops.some((s) => s.toLowerCase().includes(q)) ||
          c.preferredSectors.some((s) => s.toLowerCase().includes(q))
      );
    }
    return result;
  }, [customers, search, filterShop]);

  if (loading) return <main style={{ padding: 40 }}>Loading…</main>;
  if (!session || !isAdmin) return <main style={{ padding: 40 }}><a href="/">← Back</a><h1>Admin access required</h1></main>;

  return (
    <AdminShell activeKey="customers">
      <div>
        <h2 style={{ margin: "0 0 16px", fontSize: 24 }}>Customers</h2>
        <p className="muted" style={{ marginBottom: 16 }}>
          Full profiles with shopping activity, spending, and preferred sectors.
        </p>

        <div style={{ display: "flex", gap: 8, flexWrap: "wrap", marginBottom: 16 }}>
          <input className="input" style={{ flex: 1, minWidth: 200 }} placeholder="Search customer id, shop, sector…" value={search} onChange={(e) => setSearch(e.target.value)} />
          <select className="input" style={{ minWidth: 160 }} value={filterShop} onChange={(e) => setFilterShop(e.target.value)}>
            <option value="">All shops</option>
            {Array.from(new Set(customers.flatMap((c) => c.shops))].map((shop) => (
              <option key={shop} value={shop}>{shop}</option>
            ))}
          </select>
        </div>

        {loadingData ? (
          <p className="muted">Loading customers…</p>
        ) : filtered.length === 0 ? (
          <p className="muted">No customers found.</p>
        ) : (
          <table>
            <thead>
              <tr>
                <th>Client ID</th>
                <th>Orders</th>
                <th>Total Spending (₣)</th>
                <th>Preferred Sectors</th>
                <th>Shops</th>
                <th>Last Order</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((c) => (
                <tr key={c.clientUserId}>
                  <td>#{c.clientUserId}</td>
                  <td>{c.orders}</td>
                  <td>{money(c.totalSpending)}</td>
                  <td>{c.preferredSectors.join(", ") || "—"}</td>
                  <td>{c.shops.join(", ")}</td>
                  <td>{new Date(c.lastSeen).toLocaleString()}</td>
                  <td>
                    <a href={`/customers/${c.clientUserId}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                      View profile
                    </a>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </AdminShell>
  );
}