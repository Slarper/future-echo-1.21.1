/**
 * R2 wireframe and alpha-contour rendering path for Minecraft 1.21.1.
 *
 * <p>This package is the wireframe rendering module only. It intentionally does
 * not contain a ghost style, render event, forecast state, dedicated Warden
 * model, animation code or network code; R1/R3 own those parts.</p>
 *
 * <p>Expected integration shape for R3:</p>
 * <ol>
 *   <li>Keep a ghost-dedicated Warden model instance and animate it with the
 *       desired forecast frame.</li>
 *   <li>Call {@link net.naive.futureecho.wireframe.WardenWireframeGeometry#extractWarden}
 *       (or the texture/root overload) with the posed root. This returns
 *       immutable root-space alpha-contour segments; build the snapshot once
 *       and reuse it, rebuilding only when the model or texture changes.</li>
 *   <li>Apply the ghost/model pose to the pose stack and call
 *       {@link net.naive.futureecho.wireframe.WireframeStrokeStyle#submitDefault}
 *       or the lower-level
 *       {@link net.naive.futureecho.wireframe.WireframeLineRenderer#submitStroke}.
 *       The caller owns the buffer source and must end its batch.</li>
 * </ol>
 *
 * <p>The default visual is the 26.4-approved two-layer flat stroke: a 3 px
 * {@code #F2FFF8} core and a 6 px {@code #0A2D28} wide edge at 1080p, both with
 * the caller's alpha, with no additional glow or post-process. On 1.21.1 the
 * layers use two cached custom render types based on the vanilla line shader;
 * widths are per render type because 1.21.1 has no per-vertex line width.</p>
 */
package net.naive.futureecho.wireframe;
