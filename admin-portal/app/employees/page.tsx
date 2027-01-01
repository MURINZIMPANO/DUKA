"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../lib/auth";
import { Shop } from "../../lib/supabase";
import AdminShell from "../../components/AdminShell";

type StoreMember = {
  shop_id: string;
  user_id: number;
  employee_id: number;
  member_role: string;
  role_label?: string;
  display_name: string;
  is_active: boolean;
  joined_at: string;
};

export default function EmployeesPage() {
  const { session, loading, isAdmin, supabase } = useAuth();
  const [members, setMembers] = useState<StoreMember[]>([]);
  const [shops, setShops] = useState<Shop[]>([]);
  const [loadingData, setLoadingData] = useState(true);
  const [search, setSearch] = useState("");
  const [filterShop, setFilterShop] = useState("");
  const [filterRole, setFilterRole] = useState("");

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const [{ data: memberRows }, { data: shopRows }] = await Promise.all([
        supabase.from("store_members").select("*").order("joined_at", { ascending: false }).limit(1000),
        supabase.from("shops").select("id,name,category,district").limit(1000),
      ]);
      setMembers((memberRows as StoreMember[]) ?? []);
      setShops((shopRows as Shop[]) ?? []);
      setLoadingData(false);
    })();
  }, [supabase, isAdmin]);

  const shopMap = useMemo(() => {
    const m = new Map<string, Shop>();
    shops.forEach((s) => m.set(s.id, s));
    return m;
  }, [shops]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    let result = members as StoreMember[];
    if (filterShop) result = result.filter((m) => m.shop_id === filterShop);
    if (filterRole) result = result.filter((m) => (m.member_role || "").toLowerCase() === filterRole.toLowerCase());
    if (q) {
      result = result.filter(
        (m) =>
          (m.display_name || "").toLowerCase().includes(q) ||
          (m.member_role || "").toLowerCase().includes(q) ||
          (m.role_label || "").toLowerCase().includes(q) ||
          (shopMap.get(m.shop_id)?.name || "").toLowerCase().includes(q)
      );
    }
    return result;
  }, [members, search, filterShop, filterRole, shopMap]);

  if (loading) return <main style={{ padding: 40 }}>Loading…</main>;
  if (!session || !isAdmin) return <main style={{ padding: 40 }}><a href="/">← Back</a><h1>Admin access required</h1></main>;

  return (
    <AdminShell activeKey="employees">
      <div>
        <h2 style={{ margin: "0 0 16px", fontSize: 24 }}>Employees</h2>
        <p className="muted" style={{ marginBottom: 16 }}>
          Store-bound staff directory. Searchable by store and role.
        </p>

        <div style={{ display: "flex", gap: 8, flexWrap: "wrap", marginBottom: 16 }}>
          <input className="input" style={{ flex: 1, minWidth: 200 }} placeholder="Search name, role, shop…" value={search} onChange={(e) => setSearch(e.target.value)} />
          <select className="input" style={{ minWidth: 160 }} value={filterShop} onChange={(e) => setFilterShop(e.target.value)}>
            <option value="">All stores</option>
            {shops.map((s) => (
              <option key={s.id} value={s.id}>{s.name}</option>
            ))}
          </select>
          <select className="input" style={{ minWidth: 140 }} value={filterRole} onChange={(e) => setFilterRole(e.target.value)}>
            <option value="">All roles</option>
            {Array.from(new Set(members.map((m) => m.member_role))].map((r) => (
              <option key={r} value={r}>{r}</option>
            ))}
          </select>
        </div>

        {loadingData ? (
          <p className="muted">Loading employees…</p>
        ) : filtered.length === 0 ? (
          <p className="muted">No employees found.</p>
        ) : (
          <table>
            <thead>
              <tr>
                <th>Name</th>
                <th>Role</th>
                <th>Assigned Role</th>
                <th>store_id</th>
                <th>Shop</th>
                <th>Status</th>
                <th>Joined</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((m) => {
                const shop = shopMap.get(m.shop_id);
                return (
                  <tr key={`${m.shop_id}:${m.user_id}`}>
                    <td>
                      {m.display_name || "—"}
                      <span className="muted"> (#{m.user_id})</span>
                    </td>
                    <td>
                      <span className="badge active">{m.member_role}</span>
                    </td>
                    <td>{m.role_label || m.member_role || "—"}</td>
                    <td>
                      <code style={{ fontSize: 12 }}>{m.shop_id}</code>
                    </td>
                    <td>
                      {shop ? (
                        <a href={`/stores/${encodeURIComponent(shop.id)}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                          {shop.name}
                        </a>
                      ) : (
                        "—"
                      )}
                    </td>
                    <td>
                      <span className={`badge ${m.is_active ? "active" : "flagged"}`}>
                        {m.is_active ? "Active" : "Inactive"}
                      </span>
                    </td>
                    <td>{new Date(m.joined_at).toLocaleDateString()}</td>
                    <td>
                      <a href={`/employees/${m.user_id}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                        View profile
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