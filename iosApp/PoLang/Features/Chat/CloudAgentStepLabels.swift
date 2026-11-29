import Foundation

enum CloudAgentStepLabels {
    static func key(for tool: String) -> String? {
        switch tool {
        case "get_gallery_summary": "cloud_agent_step_gallery_summary"
        case "search_media": "cloud_agent_step_search_media"
        case "refine_media_search": "cloud_agent_step_refine_search"
        case "run_gallery_script": "cloud_agent_step_run_script"
        case "render_ui", "render_ui_openui": "cloud_agent_step_compose_card"
        case "render_html": "cloud_agent_step_build_page"
        default: nil
        }
    }
}
