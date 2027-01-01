"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../lib/auth";
import { Shop, ShopProduct, priceRangeSymbol } from "../../lib/supabase";

interface StoreMember {
  shop_id: string;
  user_id: number;
  employee_id: number;
  member_role: string;
  role_label?: string;
  display_name: string;
  is_active: boolean;
  joined_at: string;
}

export default function StoresSection({
  onSectionChange,
}: {
  onSectionChange: (key: string) => void;
}) {
  const { supabase, session, isAdmin } = useAuth();
  const [shops, setShops] = useState<Shop[]>([]);
  const [filterCategory, setFilterCategory] = useState("");
  const [filterStatus, setFilterStatus] = useState("");
  const [filterDistrict, setFilterDistrict] = useState("");
  const [search, setSearch] = useState("");

  useEffect(() => {
    (async () => {
      const { data } = await supabase
        .from("shops")
        .select("*")
        .order("registered_at", { ascending: false })
        .limit(1000);
      setShops((data as Shop[]) ?? []);
    })();
  }, [supabase]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    let result = shops as Shop[];
    if (filterCategory) {
      result = result.filter((s) => s.category.toLowerCase() === filterCategory.toLowerCase());
    }
    if (filterStatus) {
      const status = filterStatus.toLowerCase();
      result = result.filter((s) => {
        if (status === "active") return !s.is_flagged;
        if (status === "flagged") return s.is_flagged;
        return true;
      });
    }
    if (filterDistrict) {
      result = result.filter((s) => s.district.toLowerCase() === filterDistrict.toLowerCase());
    }
    if (q) {
      result = result.filter(
        (s) =>
          s.name.toLowerCase().includes(q) ||
          s.category.toLowerCase().includes(q) ||
          s.district.toLowerCase().includes(q)
      );
    }
    return result;
  }, [shops, filterCategory, filterStatus, filterDistrict, search]);

  const shopMap = useMemo<Record<string, Shop>>(
    (members: StoreMember[]) => {
      const m = new Map<string, Shop>();
      (members ?? []).forEach((m) => m.shop_id && m.shop_id !== "" && m.shop_id in filtered.map((s) => s.id));
      return m;
    },
    [filtered]
  );

  // Load store members for employee counts
  const [membersMap, setMembersMap] = useState<Record<string, StoreMember[]>>({});

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const { data } = await supabase
        .from("store_members")
        .select("*")
        .order("joined_at", { ascending: false });
      const map = (data as StoreMember[][] ??
        [])
        .reduce((acc, row) => {
          const sid = row.shop_id;
          if (!acc[sid]) acc[sid] = [];
          acc[sid].push(row as StoreMember);
          return acc;
        }, {} as Record<string, StoreMember[]>);
      setMembersMap(map);
    })();
  }, [supabase, isAdmin]);

  const handleSection = (key: string) => {
    onSectionChange(key);
  };

  if (loadingShops) return <p className="muted">Loading shops…</p>;
  if (shops.length === 0) return <p className="muted">No shops registered yet.</p>;

  // Compute employee counts per shop
  const shopEmployeeCounts = useMemo<Record<string, number>>(() => {
    const m = new Map<string, number>();
    Object.keys(membersMap).forEach((shopId) => {
      const ms = membersMap[shopId];
      m.set(shopId, ms.filter((m) => m.is_active).length);
    });
    return m;
  }, [membersMap]);

  return (
    <main style={{ maxWidth: 1200, margin: "0 auto", padding: 24 }}>
      <section style={{ marginBottom: 24 }}>
        <h2 style={{ margin: "0 0 12px", fontSize: 22 }}>Live Store Directory</h2>

        <div style={{ marginBottom: 16, flexWrap: "wrap", gap: 8 }}>
          <input
            className="input"
            style={{ flex: 1, maxWidth: 280 }}
            placeholder="Search shops…"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
          <select
            className="input"
            style={{ marginLeft: 8, minWidth: 140 }}
            onChange={(e) => setFilterCategory(e.target.value)}
          >
            <option value="">All categories</option>
            {[...new Set(filtered.map((s) => s.category))].map((cat) => (
              <option key={cat} value={cat}>{cat}</option>
            ))}
          </select>
          <select
            className="input"
            style={{ marginLeft: 8, minWidth: 140 }}
            onChange={(e) => setFilterDistrict(e.target.value)}
          >
            <option value="">All districts</option>
            {[...new Set(filtered.map((s) => s.district))].map((dist) => (
              <option key={dist} value={dist}>{dist}</option>
            ))}
          </select>
          <select
            className="input"
            style={{ marginLeft: 8 }}
            onChange={(e) => setFilterStatus(e.target.value)}
          >
            <option value="">All statuses</option>
            <option value="active">Active</option>
            <option value="flagged">Flagged</option>
          </select>
        </div>

        <section style={{ marginTop: 20, borderRadius: 12, padding: 16, background: "#fff", border: "1px solid var(--mist)" }}>
          <table style={{ width: "100%", borderCollapse: "collapse" }}>
            <thead>
              <tr>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, fontWeight: 600, color: "var(--forest)" }}>Shop</th>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, color: "var(--ink)" }}>Category</th>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, color: "var(--ink)" }}>District</th>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, color: "var(--ink)" }}>Products</th>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, color: "var(--ink)" }}>Revenue</th>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, color: "var(--ink)" }}>Status</th>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, color: "var(--ink)" }}>Actions</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((s) => {
                const employees = shopEmployeeCounts[s.id] ?? 0;
                const revenue = Number(s.avg_price ?? 0) * (s.product_count ?? 0);
                return (
                  <tr key={s.id} style={{ borderBottom: "1px solid var(--mist)" }}>
                    <td style={{ padding: 8, fontSize: 13 }}>
                      <a href={`/shops/${encodeURIComponent(s.id)}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                        {s.name}
                      </a>
                    </td>
                    <td style={{ padding: 8, fontSize: 13 }}>{s.category}</td>
                    <td style={{ padding: 8, fontSize: 13 }}>{s.district || "—"}</td>
                    <td style={{ padding: 8, fontSize: 13 }}>{s.product_count}</td>
                    <td style={{ padding: 8, fontSize: 13 }}>{money(revenue)}</td>
                    <td style={{ padding: 8, fontSize: 13 }}>
                      <span className={`badge ${s.is_flagged ? "flagged" : "active"}`}>
                        {s.is_flagged ? "Flagged" : "Active"}
                      </span>
                    </td>
                    <td style={{ padding: 8, fontSize: 13 }}>
                      <a href={`/shops/${encodeURIComponent(s.id)}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                        View
                      </a>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </section>
      </section>

      {/* Drill-down area */}
      <section style={{ marginTop: 32, borderRadius: 12, padding: 24, background: "#fff", border: "1px solid var(--mist)" }}>
        <h2 style={{ margin: "0 0 16px", fontSize: 22 }}>Shop Details</h2>

        {filtered.length > 0 ? (
          filtered.map((s) => {
            // Load products for this shop
            const products: ShopProduct[] = [];
            // We'll show basic info; products loaded on demand

            const employees = shopEmployeeCounts[s.id] ?? 0;

            return (
              <div key={s.id} style={{ marginBottom: 32, paddingBottom: 24, borderBottom: "1px solid var(--mist)" }}>
                <h3 style={{ margin: "0 0 8px", fontSize: 20 }}>{s.name}</h3>
                <div style={{ display: "flex", gap: 12, marginBottom: 12, flexWrap: "wrap" }}>
                  <div>
                    <span className="muted" style={{ fontSize: 13, textTransform: "uppercase" }}>Category</span>
                    <span style={{ fontWeight: 600 }}>{s.category}</span>
                  </div>
                  <div>
                    <span className="muted" style={{ fontSize: 13, textTransform: "uppercase" }}>District</span>
                    <span style={{ fontWeight: 600 }}>{s.district || "—"}</span>
                  </div>
                  <div>
                    <span className="muted" style={{ fontSize: 13, textTransform: "uppercase" }}>Employees</span>
                    <span style={{ fontWeight: 600 }}>{employees}</span>
                  </div>
                </div>

                {/* Paid plan status */}
                {s.plan_tier !== undefined && (
                  <div style={{ margin: "8px 0", fontSize: 13 }}>
                    <span className="muted" style={{ fontSize: 13, textTransform: "uppercase" }}>Paid Plan</span>
                    <span style={{ fontWeight: 600, color: "var(--forest)" }}>
                      {s.plan_tier || "Free / None"}
                    </span>
                  </div>
                )}

                {/* Product catalog */}
                <div style={{ marginTop: 20 }}>
                  <h4 style={{ margin: "0 0 8px", fontSize: 14 }}>Product catalog ({s.product_count} items)</h4>
                  {s.product_count > 0 ? (
                    <table style={{ width: "100%", borderCollapse: "collapse" }}>
                      <thead>
                        <tr>
                          <th style={{ padding: 6, fontSize: 12, fontWeight: 600, color: "var(--forest)" }}>Product</th>
                          <th style={{ padding: 6, fontSize: 12, color: "var(--ink)" }}>Price (₣)</th>
                        </tr>
                      </thead>
                      <tbody>
                        {/* Products loaded via separate query; showing placeholder if none */}
                        {s.product_count > 0 ? (
                          // Would query shop_products; placeholder for now
                          <tr>
                            <td style={{ padding: 6, fontSize: 13 }} colspan={2}>
                              <p className="muted">Products synced from shop devices</p>
                            </td>
                          </tr>
                        ) : (
                          <tr>
                            <td style={{ padding: 6, fontSize: 13 }} colspan={2}>
                              <p className="muted">No products registered yet</p>
                            </td>
                          </tr>
                        )}
                      </tbody>
                    </table>
                  ) : (
                    <p className="muted">No products registered yet</p>
                  )}
                </div>

                {/* Admin controls */}
                {isAdmin && (
                  <div style={{ marginTop: 20, paddingTop: 16, borderTop: "1px solid var(--mist)" }}>
                    <button
                      className={`button ${s.is_flagged ? "secondary" : "danger"}`
                      }
                      style={{
                        width: "100%",
                        padding: "10px",
                        fontSize: 14,
                      }}
                      onClick={() => {
                        // Toggle flag
                        supabase
                          .from("shops")
                          .update({ is_flagged: !s.is_flagged })
                          .eq("id", s.id)
                          .select();
                        // Reload would be nice but out of scope for this component
                      }}
                    >
                      {s.is_flagged ? "Unflag shop" : "Flag shop"}
                    </button>
                  </div>
                )}
              </div>
            );
          })
        ) : (
          <p className="muted">Select a shop to view details.</p>
        )}
      </section>
    </main>
  );
}