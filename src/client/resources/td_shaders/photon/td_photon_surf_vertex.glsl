    // Terrain Diffusion: the vertices of the surf's mesh (SurfVertices), inside gbuffers_water's main()
    td_surf0 = vec4(0.0);
    td_surf1 = vec4(0.0);
    td_surf_normal = vec3(0.0, 1.0, 0.0);
    if (mc_Entity.y > 76.5 && mc_Entity.y < 77.5) {
        bool td_spray = gl_Color.a > 0.85;
        bool td_sand = gl_Color.a > 0.52 && gl_Color.a < 0.60;
        td_surf0 = vec4(gl_Color.r, td_sand ? 0.0 : gl_Color.g, td_spray ? 0.1 : 4.0 * gl_Color.b, td_spray ? 0.0 : td_sand ? 0.25 : gl_Color.a);
        td_surf1 = vec4(gl_MultiTexCoord0.xy, td_spray ? 1.0 + 4.0 * gl_Color.b : 1.0, td_spray ? 1.0 : td_sand ? -1.0 - gl_Color.g : 0.0);
        vec2 td_o = gl_MultiTexCoord1.xy * (1.0 / 32000.0);
        td_surf_normal = vec3(td_o.x, 1.0 - abs(td_o.x) - abs(td_o.y), td_o.y);
        if (td_surf_normal.y < 0.0) {
            td_surf_normal.xz = (1.0 - abs(td_o.yx)) * vec2(td_o.x >= 0.0 ? 1.0 : -1.0, td_o.y >= 0.0 ? 1.0 : -1.0);
        }
        td_surf_normal = normalize(td_surf_normal);
        uv = mc_midTexCoord;
        light_levels = vec2(0.0, 1.0);
        tint = vec4(at_midBlock * (1.0 / 127.0), 1.0);
    }
