"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../lib/auth";
import { Shop, money } from "../../lib/supabase";
import AdminShell from "../../components/AdminShell";

export default function StoresPage() {
  const { session, loading, isAdmin, signOut, supabase } = useAuth();
  const [shops, setShops] = useState<Shop[]>([]);
  const [loadingShops, setLoadingShops] = useState(true);
  const [search, setSearch] = useState("");
  const [filterCategory, setFilterCategory] = useState("");
  const [filterDistrict, setFilterDistrict] = useState("");
  const [filterStatus, setFilterStatus] = useState("");

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const { data } = await supabase.from("shops").select("*").order("registered_at", { ascending: false }).limit(1000);
      setShops((data as Shop[]) ?? []);
      setLoadingShops(false);
    })();
  }, [supabase, isAdmin]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    let result = shops as Shop[];
    if (filterCategory) result = result.filter((s) => s.category.toLowerCase() === filterCategory.toLowerCase());
    if (filterDistrict) result = result.filter((s) => s.district.toLowerCase() === filterDistrict.toLowerCase());
    if (filterStatus) {
      result = result.filter((s) => {
        if (filterStatus === "active") return !s.is_flagged;
        if (filterStatus === "flagged") return s.is_flagged;
        return true;
      });
    }
    if (q) result = result.filter((s) => s.name.toLowerCase().includes(q) || s.category.toLowerCase().includes(q) || s.district.toLowerCase().includes(q));
    return result;
  }, [shops, search, filterCategory, filterDistrict, filterStatus]);

  if (loading) return <main style={{ padding: 40 }}>Loading…</main>;
  if (!session || !isAdmin) return <main style={{ padding: 40 }}><a href="/">← Back</a><h1>Admin access required</h1></main>;

  return (
    <AdminShell activeKey="stores">
      <div>
        <h2 style={{ margin: "0 0 16px", fontSize: 24 }}>Live Store Directory</h2>
        <p className="muted" style={{ marginBottom: 16 }}>
          Searchable and filterable by sector, status, region, and active/suspended state.
        </p>

        <div style={{ display: "flex", gap: 8, flexWrap: "wrap", marginBottom: 16 }}>
          <input className="input" style={{ flex: 1, minWidth: 200 }} placeholder="Search shops…" value={search} onChange={(e) => setSearch(e.target.value)} />
          <select className="input" style={{ minWidth: 140 }} value={filterCategory} onChange={(e) => setFilterCategory(e.target.value)}>
            <option value="">All categories</option>
            {Array.from(new Set(shops.map((s) => s.category))].map((cat) => (
              <option key={cat} value={cat}>{cat}</option>
            ))}
          </select>
          <select className="input" style={{ minWidth: 140 }} value={filterDistrict} onChange={(e) => setFilterDistrict(e.target.value)}>
            <option value="">All districts</option>
            {Array.from(new Set(shops.map((s) => s.district))].map((dist) => (
              <option key={dist} value={dist}>{dist}</option>
            ))}
          </select>
          <select className="input" style={{ minWidth: 120 }} value={filterStatus} onChange={(e) => setFilterStatus(e.target.value)}>
            <option value="">All statuses</option>
            <option value="active">Active</option>
            <option value="flagged">Flagged / Suspended</option>
          </select>
        </div>

        {loadingShops ? (
          <p className="muted">Loading stores…</p>
        ) : filtered.length === 0 ? (
          <p className="muted">No shops match your filters.</p>
        ) : (
          <table>
            <thead>
              <tr>
                <th>Shop</th>
                <th>Category</th>
                <th>District</th>
                <th>Products</th>
                <th>Revenue (₣)</th>
                <th>Rating</th>
                <th>Status</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((s) => {
                const revenue = Number(s.avg_price ?? 0) * (s.product_count ?? 0);
                return (
                  <tr key={s.id}>
                    <td>
                      <a href={`/shops/${encodeURIComponent(s.id)}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                        {s.name}
                      </a>
                    </td>
                    <td>{s.category}</td>
                    <td>{s.district || "—"}</td>
                    <td>{s.product_count}</td>
                    <td>{money(revenue)}</td>
                    <td>{s.rating_count > 0 ? `${Number(s.rating_average).toFixed(1)} (${s.rating_count})` : "—"}</td>
                    <td>
                      <span className={`badge ${s.is_flagged ? "flagged" : "active"}`}>
                        {s.is_flagged ? "Flagged" : "Active"}
                      </span>
                    </td>
                    <td>
                      <a href={`/shops/${encodeURIComponent(s.id)}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                        View details
                      </a>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </div>
    </AdminShell>
  );
}