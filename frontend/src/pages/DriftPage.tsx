/**
 * Trang kiểm tra sai lệch tài liệu (Documentation Drift) so với mã nguồn hiện tại.
 * TODO: Hiển thị danh sách tài liệu có dấu hiệu lỗi thời so với commit mới nhất.
 */
import { useState } from "react";

type DriftAlert = {
    id: number;
    title: string;
    reason: string;
    severity: string;
    status: string;
    docId: string;
};

const API = "http://localhost:8080/api/projects";

export default function DriftPage() {
    const [projectId, setProjectId] = useState("1");
    const [alerts, setAlerts] = useState<DriftAlert[]>([]);
    const [loading, setLoading] = useState(false);
    const [message, setMessage] = useState("");

    async function fetchAlerts() {
        const response = await fetch(
            `${API}/${projectId}/drift-alerts?status=OPEN`
        );

        if (!response.ok) {
            throw new Error(await response.text());
        }

        const data = await response.json();
        setAlerts(data.alerts ?? []);
        return data.count;
    }

    async function loadAlerts() {
        setLoading(true);
        setMessage("");

        try {
            const count = await fetchAlerts();
            setMessage(`Có ${count} cảnh báo.`);
        } catch (error) {
            setMessage(String(error));
        } finally {
            setLoading(false);
        }
    }

    async function updateDocument(alertId: number) {
        setLoading(true);
        setMessage("Đang cập nhật tài liệu...");

        try {
            const response = await fetch(
                `${API}/${projectId}/drift-alerts/${alertId}/update`,
                { method: "POST" }
            );

            if (!response.ok) {
                throw new Error(await response.text());
            }

            setAlerts(old => old.filter(a => a.id !== alertId));

            try {
                await fetchAlerts();
                setMessage("Cập nhật tài liệu thành công.");
            } catch {
                setMessage(
                    "Đã cập nhật tài liệu nhưng chưa tải lại được danh sách."
                );
            }
        } catch (error) {
            setMessage(String(error));
        } finally {
            setLoading(false);
        }
    }

    return (
        <div style={{ padding: 24 }}>
            <h1>Kiểm tra sai lệch tài liệu (Drift)</h1>

            <div style={{ display: "flex", gap: 12 }}>
                <input
                    type="number"
                    min="1"
                    value={projectId}
                    disabled={loading}
                    onChange={e => {
                        setProjectId(e.target.value);
                        setAlerts([]);
                        setMessage("");
                    }}
                />

                <button
                    disabled={loading || !projectId}
                    onClick={loadAlerts}
                >
                    Xem cảnh báo
                </button>
            </div>

            <p>{message}</p>

            {alerts.map(alert => (
                <div
                    key={alert.id}
                    style={{
                        border: "1px solid #dc2626",
                        borderRadius: 8,
                        padding: 16,
                        marginBottom: 12
                    }}
                >
                    <h3>{alert.title}</h3>

                    <p>Mã tài liệu: {alert.docId}</p>

                    <p style={{ color: "#dc2626" }}>
                        {alert.severity}
                    </p>

                    <p>{alert.reason}</p>

                    <button
                        disabled={
                            loading ||
                            alert.severity !== "MAJOR_DRIFT"
                        }
                        onClick={() => updateDocument(alert.id)}
                    >
                        {loading
                            ? "Đang xử lý..."
                            : "Cập nhật tài liệu"}
                    </button>
                </div>
            ))}
        </div>
    );
}

