"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../lib/auth";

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

type ShopLite = {
  id: string;
  name: string;
  category: string;
  district: string;
};

type ClientSaleRow = {
  client_user_id: number;
  shop_name: string;
  created_at: string;
};

type ClientAccount = {
  clientUserId: number;
  shops: string;
  lastSeen: string;
  orders: number;
};

export default function AccountsPage() {
  const { supabase, session, isAdmin, loading: authLoading } = useAuth();
  const [members, setMembers] = useState<StoreMember[]>([]);
  const [shops, setShops] = useState<ShopLite[]>([]);
  const [sales, setSales] = useState<ClientSaleRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [search, setSearch] = useState("");

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const [{ data: memberRows }, { data: shopRows }, { data: saleRows }] =
        await Promise.all([
          supabase
            .from("store_members")
            .select("*")
            .order("joined_at", { ascending: false })
            .limit(1000),
          supabase
            .from("shops")
            .select("id,name,category,district")
            .limit(1000),
          supabase
            .from("client_sales")
            .select("client_user_id,shop_name,created_at")
            .order("created_at", { ascending: false })
            .limit(1000),
        ]);
      setMembers((memberRows as StoreMember[]) ?? []);
      setShops((shopRows as ShopLite[]) ?? []);
      setSales((saleRows as ClientSaleRow[]) ?? []);
      setLoading(false);
    })();
  }, [supabase, isAdmin]);

  const shopMap = useMemo(() => {
    const m = new Map<string, ShopLite>();
    shops.forEach((s) => m.set(s.id, s));
    return m;
  }, [shops]);

  const clients = useMemo<ClientAccount[]>(() => {
    const m = new Map<number, ClientAccount>();
    sales.forEach((row) => {
      const id = Number(row.client_user_id ?? 0);
      if (!id) return;
      const existing = m.get(id);
      if (existing) {
        existing.orders += 1;
        if (row.shop_name && !existing.shops.includes(row.shop_name)) {
          existing.shops = existing.shops
            ? `${existing.shops}, ${row.shop_name}`
            : row.shop_name;
        }
      } else {
        m.set(id, {
          clientUserId: id,
          shops: row.shop_name || "—",
          lastSeen: row.created_at,
          orders: 1,
        });
      }
    });
    return Array.from(m.values()).sort((a, b) => b.orders - a.orders);
  }, [sales]);

  const filteredMembers = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return members;
    return members.filter((m) => {
      const shop = shopMap.get(m.shop_id);
      return (
        (m.display_name || "").toLowerCase().includes(q) ||
        (m.member_role || "").toLowerCase().includes(q) ||
        (m.role_label || "").toLowerCase().includes(q) ||
        (shop?.name || "").toLowerCase().includes(q) ||
        (shop?.district || "").toLowerCase().includes(q) ||
        String(m.shop_id).toLowerCase().includes(q)
      );
    });
  }, [members, shopMap, search]);

  if (authLoading) return <main style={{ padding: 40 }}>Loading…</main>;
  if (!session || !isAdmin) {
    return (
      <main style={{ padding: 40 }}>
        <a href="/">← Back to sign-in</a>
        <h1>Admin access required</h1>
        <p className="muted">
          Only platform admins (on the <code>admin_users</code> allowlist) can
          view registered accounts.
        </p>
      </main>
    );
  }

  const owners = filteredMembers.filter((m) => m.member_role === "owner");
  const employees = filteredMembers.filter((m) => m.member_role !== "owner");

  return (
    <main style={{ maxWidth: 1100, margin: "0 auto", padding: 24 }}>
      <a href="/">← All shops</a>
      <header
        style={{
          display: "flex",
          justifyContent: "space-between",
          alignItems: "center",
          margin: "14px 0 20px",
        }}
      >
        <div>
          <h1 style={{ margin: 0 }}>Registered accounts</h1>
          <p className="muted" style={{ margin: "4px 0 0" }}>
            Store owners and employees synced from the app, with role and store_id.
            Clients stay device-local; only confirmed purchase ids reach the server.
          </p>
        </div>
        <input
          className="input"
          style={{ maxWidth: 280 }}
          placeholder="Search name, role, shop…"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
      </header>

      <section className="stat-grid">
        <div className="card">
          <div className="muted">Store owners</div>
          <div className="stat-number">{owners.length}</div>
        </div>
        <div className="card">
          <div className="muted">Employees</div>
          <div className="stat-number">{employees.length}</div>
        </div>
        <div className="card">
          <div className="muted">Shops with accounts</div>
          <div className="stat-number">
            {new Set(members.map((m) => m.shop_id)).size}
          </div>
        </div>
        <div className="card">
          <div className="muted">Client ids (confirmed orders)</div>
          <div className="stat-number">{clients.length}</div>
        </div>
      </section>

      {loading ? (
        <p className="muted">Loading accounts…</p>
      ) : (
        <>
          <section style={{ marginTop: 28 }}>
            <h2 style={{ fontSize: 16 }}>
              Store owners ({filteredMembers.filter((m) => m.member_role === "owner").length})
            </h2>
            <MemberTable
              members={owners}
              shopMap={shopMap}
              emptyText="No owners synced yet."
            />
          </section>

          <section style={{ marginTop: 28 }}>
            <h2 style={{ fontSize: 16 }}>
              Employees ({filteredMembers.filter((m) => m.member_role !== "owner").length})
            </h2>
            <MemberTable
              members={employees}
              shopMap={shopMap}
              emptyText="No employees synced yet."
            />
          </section>

          <section style={{ marginTop: 28 }}>
            <h2 style={{ fontSize: 16 }}>Clients ({clients.length})</h2>
            <p className="muted" style={{ marginTop: 0 }}>
              Client accounts are created on the device only. This list shows the
              numeric client ids seen on confirmed orders.
            </p>
            {clients.length === 0 ? (
              <p className="muted">No confirmed client orders yet.</p>
            ) : (
              <table>
                <thead>
                  <tr>
                    <th>Client id</th>
                    <th>Orders</th>
                    <th>Shops</th>
                    <th>Last order</th>
                  </tr>
                </thead>
                <tbody>
                  {clients.map((c) => (
                    <tr key={c.clientUserId}>
                      <td>#{c.clientUserId}</td>
                      <td>{c.orders}</td>
                      <td>{c.shops}</td>
                      <td>{new Date(c.lastSeen).toLocaleString()}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>
        </>
      )}
    </main>
  );
}

function MemberTable({
  members,
  shopMap,
  emptyText,
}: {
  members: StoreMember[];
  shopMap: Map<string, ShopLite>;
  emptyText: string;
}) {
  if (members.length === 0) return <p className="muted">{emptyText}</p>;
  return (
    <table>
      <thead>
        <tr>
          <th>Name</th>
          <th>Role</th>
          <th>Assigned role</th>
          <th>store_id</th>
          <th>Shop</th>
          <th>Status</th>
          <th>Joined</th>
        </tr>
      </thead>
      <tbody>
        {members.map((m) => {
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
                  <a href={`/shops/${encodeURIComponent(shop.id)}`}>
                    {shop.name}
                  </a>
                ) : (
                  "—"
                )}
                {shop?.district ? (
                  <span className="muted"> · {shop.district}</span>
                ) : null}
              </td>
              <td>
                <span className={`badge ${m.is_active ? "active" : "flagged"}`}>
                  {m.is_active ? "Active" : "Inactive"}
                </span>
              </td>
              <td>{new Date(m.joined_at).toLocaleDateString()}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
