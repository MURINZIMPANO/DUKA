"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../../lib/auth";
import { Shop, money } from "../../../lib/supabase";
import AdminShell from "../../../components/AdminShell";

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

export default function EmployeeDetailPage({ params }: { params: { id: string } }) {
  const { id } = params;
  const { session, loading, isAdmin, supabase } = useAuth();
  const [members, setMembers] = useState<StoreMember[]>([]);
  const [shops, setShops] = useState<Shop[]>([]);
  const [loadingData, setLoadingData] = useState(true);

  const userId = Number(id);

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const [{ data: memberRows }, { data: shopRows }] = await Promise.all([
        supabase.from("store_members").select("*").eq("user_id", userId).limit(1000),
        supabase.from("shops").select("id,name,category,district").limit(1000),
      ]);
      setMembers((memberRows as StoreMember[]) ?? []);
      setShops((shopRows as Shop[]) ?? []);
      setLoadingData(false);
    })();
  }, [supabase, isAdmin, userId]);

  const shopMap = useMemo(() => {
    const m = new Map<string, Shop>();
    shops.forEach((s) => m.set(s.id, s));
    return m;
  }, [shops]);

  const member = members.length > 0 ? members[0] : null;
  const shop = member ? shopMap.get(member.shop_id) : null;

  if (loading) return <main style={{ padding: 40 }}>Loading…</main>;
  if (!session || !isAdmin) return <main style={{ padding: 40 }}><a href="/employees">← Back</a><h1>Admin access required</h1></main>;

  return (
    <AdminShell activeKey="employees">
      <div>
        <a href="/employees" style={{ color: "var(--forest)", textDecoration: "underline" }}>← Back to employees</a>
        <h2 style={{ margin: "14px 0 16px", fontSize: 24 }}>Employee Profile #{userId}</h2>

        {loadingData ? (
          <p className="muted">Loading…</p>
        ) : !member ? (
          <p className="muted">Employee not found.</p>
        ) : (
          <>
            <section className="stat-grid" style={{ marginBottom: 24 }}>
              <div className="card">
                <div className="muted">Status</div>
                <div className="stat-number" style={{ color: member.is_active ? "var(--forest)" : "var(--clay)" }}>
                  {member.is_active ? "Active" : "Inactive"}
                </div>
              </div>
              <div className="card">
                <div className="muted">Role</div>
                <div className="stat-number" style={{ fontSize: 18, color: "var(--forest)" }}>
                  {member.role_label || member.member_role || "—"}
                </div>
              </div>
              <div className="card">
                <div className="muted">Joined</div>
                <div style={{ fontSize: 14, marginTop: 4 }}>
                  {new Date(member.joined_at).toLocaleDateString()}
                </div>
              </div>
            </section>

            <section style={{ marginBottom: 24 }}>
              <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Bound Store</h3>
              <div className="card">
                <div style={{ display: "flex", flexWrap: "wrap", gap: 24 }}>
                  <div>
                    <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>store_id</div>
                    <div><code style={{ fontSize: 12 }}>{member.shop_id}</code></div>
                  </div>
                  <div>
                    <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>Store Name</div>
                    <div>
                      {shop ? (
                        <a href={`/stores/${encodeURIComponent(shop.id)}`} style={{ color: "var(--forest)", textDecoration: "underline" }}>
                          {shop.name}
                        </a>
                      ) : (
                        "—"
                      )}
                    </div>
                  </div>
                  <div>
                    <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>Sector</div>
                    <div>{shop?.category || "—"}</div>
                  </div>
                  <div>
                    <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>District</div>
                    <div>{shop?.district || "—"}</div>
                  </div>
                </div>
              </div>
            </section>

            <section style={{ marginBottom: 24 }}>
              <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Account Details</h3>
              <div className="card">
                <div style={{ display: "flex", flexWrap: "wrap", gap: 24 }}>
                  <div>
                    <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>User ID</div>
                    <div>{member.user_id}</div>
                  </div>
                  <div>
                    <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>Employee ID</div>
                    <div>{member.employee_id}</div>
                  </div>
                  <div>
                    <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>Member Role</div>
                    <div>{member.member_role}</div>
                  </div>
                  <div>
                    <div className="muted" style={{ fontSize: 11, textTransform: "uppercase" }}>Display Name</div>
                    <div>{member.display_name || "—"}</div>
                  </div>
                </div>
              </div>
            </section>

            <section>
              <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Performance / Activity</h3>
              <div className="card">
                <p className="muted">
                  Performance metrics (sales processed, orders fulfilled) are tracked locally on the shop device.
                  Server-side activity data is limited to account membership and chat participation.
                </p>
              </div>
            </section>
          </>
        )}
      </div>
    </AdminShell>
  );
}